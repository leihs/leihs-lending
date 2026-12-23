(ns leihs.lending.server.resources.availability
  (:require
   [clojure.set :as set]
   [honey.sql :refer [format] :rename {format sql-format}]
   [honey.sql.helpers :as sql]
   [java-time :as jt]
   [leihs.core.availability.changes :as ch]
   [leihs.core.availability.core :as av]
   [leihs.core.availability.pool :as pool]
   [leihs.core.availability.queries :as q]
   [leihs.lending.server.resources.entitlement-groups :as entitlement-groups]
   [leihs.lending.server.resources.reservations :as res]
   [next.jdbc.sql :refer [query] :rename {query jdbc-query}]))

(defn- memberships
  "Set of [reservation-id entitlement-group-id] for the groups of the
  reservations' users, from the same source as the allocation."
  [tx reservation-ids]
  (if (empty? reservation-ids)
    #{}
    (-> res/base-sqlmap
        (sql/select :entitlement_groups_users.entitlement_group_id)
        (sql/join :entitlement_groups_users
                  [:= :entitlement_groups_users.user_id :reservations.user_id])
        (sql/where [:in :reservations.id reservation-ids])
        sql-format
        (->> (jdbc-query tx)
             (map (juxt :id :entitlement_group_id))
             set))))

(defn- group->row
  [member? [group-id {:keys [in-quantity running-reservations]}]]
  (let [general? (= group-id :general)]
    {:entitlement_group_id (when-not general? group-id)
     :in_quantity in-quantity
     :reservation_ids running-reservations
     :foreign_reservation_ids (if general?
                                []
                                (remove #(member? [% group-id]) running-reservations))}))

(defn get-multiple
  "Raw availability changes of the model in the pool, sorted by date, starting
  today. Each change holds until the next one. General group comes first, the
  others follow sorted by name, as allocated."
  [{{tx :tx pool-id :pool-id} :request} _ {model-id :id}]
  (let [positions (->> (q/get-inventory-pool-and-model-group-ids tx model-id pool-id)
                       (map-indexed (fn [i group-id] [group-id i]))
                       (into {:general -1}))
        changes (ch/main tx model-id pool-id)
        member? (->> (vals changes)
                     (mapcat vals)
                     (mapcat :running-reservations)
                     distinct
                     (memberships tx))]
    (->> changes
         (sort-by key)
         (map (fn [[date groups]]
                {:date date
                 :groups (->> groups
                              (sort-by (fn [[group-id _]] (positions group-id)))
                              (map #(group->row member? %)))})))))

(defn- assert-group-in-pool! [tx pool-id group-id]
  (when-not (-> entitlement-groups/base-sqlmap
                (sql/where [:= :entitlement_groups.id group-id])
                (sql/where [:= :entitlement_groups.inventory_pool_id pool-id])
                sql-format
                (->> (jdbc-query tx))
                seq)
    (throw (ex-info "Entitlement group not found" {:status 404}))))

(defn- get-group-ids
  "General group plus the given group or the user's groups."
  [tx pool-id user-id entitlement-group-id]
  (when (= (some? user-id) (some? entitlement-group-id))
    (throw (ex-info "Exactly one of userId or entitlementGroupId is required"
                    {:status 422})))
  (if entitlement-group-id
    (do (assert-group-in-pool! tx pool-id entitlement-group-id)
        [:general entitlement-group-id])
    (cons :general (q/get-user-group-ids tx user-id))))

(defn- get-pool-calendar-data
  "Workdays (incl. max_visits) and upcoming holidays of the pool."
  [tx pool-id]
  (assoc (pool/get-workdays tx pool-id)
         :holidays (pool/get-holidays tx pool-id)))

(defn- get-visits-counts
  "Date -> number of visits (see `visits` view) in the pool, as in legacy.
  The view splits hand-overs by status, so a user with submitted and approved
  reservations on the same day counts twice (borrow counts once)."
  [tx pool-id start end]
  (-> (sql/select :date [[:count :*] :visits_count])
      (sql/from :visits)
      (sql/where [:= :inventory_pool_id pool-id]
                 [:between :date start end])
      (sql/group-by :date)
      sql-format
      (->> (jdbc-query tx)
           (map (juxt :date :visits_count))
           (into {}))))

(defn- restrictions
  "Informational only, lending managers may override them."
  [date holiday visits-count pool-data]
  (cond-> []
    (not (pool/working-day? date pool-data)) (conj :NON_WORKDAY)
    holiday (conj :HOLIDAY)
    (pool/visits-capacity-reached? date visits-count pool-data) (conj :VISITS_CAPACITY_REACHED)))

(defn- with-restrictions
  "Adds the same start and end date restrictions to each day, plus the name of
  the holiday it falls on."
  [tx pool-id start end days]
  (let [pool-data (get-pool-calendar-data tx pool-id)
        visits-counts (get-visits-counts tx pool-id start end)]
    (map (fn [{:keys [date] :as day}]
           (let [holiday (pool/get-holiday date pool-data)
                 rs (restrictions date holiday (get visits-counts date 0) pool-data)]
             (assoc day
                    :holiday_name (:name holiday)
                    :start_date_restrictions rs
                    :end_date_restrictions rs)))
         days)))

(defn- model-calendar
  [tx pool-id model-id {:keys [start-date end-date user-id entitlement-group-id
                               exclude-reservation-ids]}]
  (->> (av/booking-calendar (ch/main tx model-id pool-id exclude-reservation-ids)
                            (get-group-ids tx pool-id user-id entitlement-group-id)
                            start-date
                            end-date)
       (map #(set/rename-keys % {:quantity :available_quantity
                                 :total_quantity :total_available_quantity}))))

(defn- get-single-user-id [reservations]
  (let [user-ids (distinct (map :user_id reservations))]
    (when (> (count user-ids) 1)
      (throw (ex-info "Reservations must belong to a single user" {:status 422})))
    (first user-ids)))

(defn- reservations-calendar
  "A day is available when each model of the reservations has at least their
  summed quantity available to the user, and total available when over all
  groups, with the reservations themselves excluded. Option lines are
  ignored."
  [tx pool-id {:keys [reservation-ids start-date end-date]}]
  (let [rs (res/get-in-pool tx pool-id reservation-ids)
        group-ids (cons :general (q/get-user-group-ids tx (get-single-user-id rs)))
        availabilities (->> rs
                            (filter :model_id)
                            (group-by :model_id)
                            (map (fn [[model-id model-rs]]
                                   (let [required (apply + (map :quantity model-rs))]
                                     (->> (av/booking-calendar
                                           (ch/main tx model-id pool-id reservation-ids)
                                           group-ids
                                           start-date
                                           end-date)
                                          (map #(hash-map
                                                 :available (>= (:quantity %) required)
                                                 :total_available (>= (:total_quantity %)
                                                                      required))))))))]
    (apply map
           (fn [date & days]
             {:date date
              :available (every? :available days)
              :total_available (every? :total_available days)})
           (ch/explode-date-range start-date end-date)
           availabilities)))

(defn get-period
  "For the parent model in the pool over the whole period: quantity available
  to the user and in total, the given reservations excluded."
  [{{tx :tx pool-id :pool-id} :request}
   {:keys [start-date end-date user-id exclude-reservation-ids]}
   {model-id :id}]
  (when (jt/before? end-date start-date)
    (throw (ex-info "endDate must not be before startDate" {:status 422})))
  (res/get-available-quantities tx model-id user-id pool-id start-date end-date
                                exclude-reservation-ids))

(defn get-calendar
  "Booking calendar in the pool. For a model (parent): available quantity for
  the general group plus either the given entitlement group or the user's
  groups, and total available quantity over all groups.
  For `reservation-ids`: availability of all of them per day."
  [{{tx :tx pool-id :pool-id} :request}
   {:keys [start-date end-date] :as args}
   {model-id :id}]
  (when (jt/before? end-date start-date)
    (throw (ex-info "endDate must not be before startDate" {:status 422})))
  (->> (if model-id
         (model-calendar tx pool-id model-id args)
         (reservations-calendar tx pool-id args))
       (with-restrictions tx pool-id start-date end-date)))
