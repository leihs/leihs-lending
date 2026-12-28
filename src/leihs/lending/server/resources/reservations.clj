(ns leihs.lending.server.resources.reservations
  (:require
   [honey.sql :refer [format] :rename {format sql-format}]
   [honey.sql.helpers :as sql]
   [java-time :as t]
   [leihs.core.availability.changes :as ch]
   [leihs.core.availability.core :as av]
   [leihs.core.availability.queries :as q]
   [leihs.lending.server.middlewares.authorize :refer [lending-manager?]]
   [leihs.lending.server.resources.items :as items]
   [leihs.lending.server.resources.models :as models]
   [leihs.lending.server.resources.options :as options]
   [leihs.lending.server.resources.users :as users]
   [next.jdbc :refer [execute!]]
   [next.jdbc.sql :refer [query] :rename {query jdbc-query}]))

(def base-sqlmap
  (-> (sql/select :reservations.*)
      (sql/from :reservations)))

(defn get-multiple
  "By the parent's order, contract or `reservation-ids`. An empty id list means
  a parent without reservations (e.g. an availability change group holding
  none), not an absent filter -- HoneySQL would render it as `IN ()`."
  [{{tx :tx} :request} _ {order-id :id contract-id :contract-id reservation-ids :reservation-ids}]
  (if (and reservation-ids (empty? reservation-ids))
    []
    (-> base-sqlmap
        (cond->
         (and order-id (not reservation-ids) (not contract-id))
          (sql/where [:= :reservations.order_id order-id])
          contract-id
          (sql/where [:= :reservations.contract_id contract-id])
          reservation-ids
          (sql/where [:in :reservations.id reservation-ids]))
        sql-format
        (->> (jdbc-query tx)))))

(defn- details-sqlmap
  "Lines of the printable documents: one row per reservation, with item/model
  display fields and a price computed per legacy
  Reservation#price_or_max_price -- item.price when an item is assigned, else
  the pool's costliest borrowable item for that model.
  OptionLine rows (model_id/item_id nil, option_id set) fall back to the
  option's own inventory_code/name/price, mirroring legacy's Option#model
  returning itself."
  [pool-id]
  (-> (sql/select
       :reservations.id
       :reservations.quantity
       :reservations.start_date
       :reservations.end_date
       :reservations.returned_date
       [:items.id :item_id]
       [[:coalesce :items.inventory_code :options.inventory_code] :item_inventory_code]
       [:items.serial_number :item_serial_number]
       [:items.shelf :item_shelf]
       [:rooms.name :item_room_name]
       [:options.id :option_id]
       [:pickup_locations.name :pickup_location_name]
       [:models.id :model_id]
       [[:coalesce :models.name :options.name] :model_name]
       [:models.type :model_type]
       [:models.is_package :model_is_package]
       [:ru.firstname :returned_to_user_firstname]
       [:ru.lastname :returned_to_user_lastname]
       [:ru.login :returned_to_user_login]
       [:ru.email :returned_to_user_email]
       [:ru.delegator_user_id :returned_to_user_delegator_user_id]
       [[:case
         [:!= :reservations.item_id nil] [:* :items.price :reservations.quantity]
         [:!= :reservations.option_id nil] [:* :options.price :reservations.quantity]
         :else [:* (-> (sql/select [[:max :items.price]])
                       (sql/from :items)
                       (items/where-borrowable pool-id)
                       (sql/where [:= :items.model_id :reservations.model_id]))
                :reservations.quantity]]
        :price])
      (sql/from :reservations)
      (sql/left-join :items [:= :items.id :reservations.item_id])
      (sql/left-join :rooms [:= :rooms.id :items.room_id])
      (sql/left-join :models [:= :models.id :reservations.model_id])
      (sql/left-join :options [:= :options.id :reservations.option_id])
      (sql/left-join [:users :ru] [:= :ru.id :reservations.returned_to_user_id])
      (sql/left-join :pickup_locations
                     [:= :pickup_locations.id :reservations.pickup_location_id])
      (sql/where [:= :reservations.inventory_pool_id pool-id])
      (sql/order-by :reservations.start_date
                    [[:trim [:coalesce :models.name :options.name]] :asc]
                    [:items.inventory_code :asc]
                    :reservations.end_date
                    :reservations.id)))

(defn get-with-details-for-contract [tx contract-id pool-id]
  (-> (details-sqlmap pool-id)
      (sql/where [:= :reservations.contract_id contract-id])
      sql-format
      (->> (jdbc-query tx))))

(defn get-with-details [tx ids pool-id]
  (-> (details-sqlmap pool-id)
      (sql/where [:in :reservations.id ids])
      sql-format
      (->> (jdbc-query tx))))

(defn contract-handed-over-by-user-id [tx contract-id]
  (-> base-sqlmap
      (sql/where [:= :reservations.contract_id contract-id])
      (sql/where [:!= :reservations.handed_over_by_user_id nil])
      (sql/limit 1)
      sql-format
      (->> (jdbc-query tx))
      first
      :handed_over_by_user_id))

(defn- open-order-sqlmap
  "Excludes already-contracted (handed-over) reservations."
  [order-id]
  (-> base-sqlmap
      (sql/where [:= :order_id order-id])
      (sql/where [:= :contract_id nil])))

(defn get-for-open-order [tx order-id]
  (-> (open-order-sqlmap order-id)
      (sql/select [:models.name :model_name])
      (sql/join :models [:= :reservations.model_id :models.id])
      (sql/order-by :model_name
                    :start_date
                    :end_date
                    :reservations.id)
      sql-format
      (->> (jdbc-query tx))))

(defn get-available-quantities
  "Quantities available in the pool over the period, the given reservations
  excluded: to the user (general plus user's groups) and in total (all
  groups). Not floored, negative = overbooked."
  [tx model-id user-id pool-id start-date end-date exclude-ids]
  (let [inner-changes (ch/between (ch/main tx model-id pool-id exclude-ids)
                                  (ch/local-date start-date)
                                  (ch/local-date end-date))]
    (if (empty? inner-changes)
      {:available_quantity 0 :total_available_quantity 0}
      {:available_quantity (av/summed-for-groups
                            inner-changes
                            (cons :general (q/get-user-group-ids tx user-id)))
       :total_available_quantity (av/summed-for-groups inner-changes nil)})))

(defn get-lines
  "Groups an open order's reservations into model+pool+date-range lines,
  summing desired quantity and computing available and total available
  quantity per line.
  Drops OptionLine rows (model_id nil) -- not quantity/entitlement-limited,
  and today never present on an open order, but kept explicit since
  hand-over/contract work may attach option lines before contract_id is set."
  [{{tx :tx} :request} _ {order-id :id}]
  (->> (get-for-open-order tx order-id)
       (remove #(nil? (:model_id %)))
       (group-by (juxt :model_id :inventory_pool_id :start_date :end_date))
       (map (fn [[_ rs]]
              (let [{:keys [model_id inventory_pool_id user_id start_date end_date]} (first rs)
                    ids (mapv :id rs)]
                (merge {:model_id model_id
                        :quantity (->> rs (map :quantity) (apply +))
                        :start_date start_date
                        :end_date end_date
                        :reservation_ids ids}
                       (get-available-quantities tx model_id user_id
                                                 inventory_pool_id
                                                 start_date end_date ids)))))))

(defn- assert-order-submitted!
  "Order must belong to the pool (404) and be in submitted state (422)."
  [tx pool-id order-id]
  (when order-id
    (let [order (-> (sql/select [[:upper :state] :state])
                    (sql/from :orders)
                    (sql/where [:= :id order-id])
                    (sql/where [:= :inventory_pool_id pool-id])
                    sql-format
                    (->> (jdbc-query tx))
                    first)]
      (when-not order
        (throw (ex-info "Order not found" {:status 404})))
      (when (not= "SUBMITTED" (:state order))
        (throw (ex-info "Order is not in submitted state" {:status 422}))))))

(defn- assert-not-removing-all!
  "Only for submitted reservations -- an order under review must keep at
  least one; approved (hand-over) ones may be removed freely."
  [tx reservations]
  (let [ids (set (map :id reservations))]
    (doseq [order-id (->> reservations
                          (filter #(= "submitted" (:status %)))
                          (map :order_id)
                          distinct)]
      (when (->> (get-for-open-order tx order-id)
                 (remove #(ids (:id %)))
                 empty?)
        (throw (ex-info "Cannot remove the last reservation — reject the order instead"
                        {:status 422}))))))

(defn- assert-pool-option-exists! [tx pool-id option-id]
  (when-not (-> options/base-sqlmap
                (sql/where [:= :options.id option-id])
                (sql/where [:= :options.inventory_pool_id pool-id])
                sql-format
                (->> (jdbc-query tx))
                seq)
    (throw (ex-info "Option not found" {:status 404}))))

(defn- resolve-inventory-code
  "Mirrors legacy inventory#find: the item the pool is responsible for, else
  the pool's option. Returns reservation columns ({:model_id :item_id} or
  {:option_id}). Throws 422 if the item is retired, inside a package or only
  owned by the pool; 404 otherwise."
  [tx pool-id code]
  (let [item (items/get-by-inventory-code tx code)]
    (if (= pool-id (:inventory_pool_id item))
      (do (when (:retired item)
            (throw (ex-info "Item is retired" {:status 422})))
          (when (:parent_id item)
            (throw (ex-info "Item is part of a package" {:status 422})))
          {:model_id (:model_id item) :item_id (:id item)})
      (or (some->> (options/get-by-inventory-code tx pool-id code)
                   :id
                   (hash-map :option_id))
          (when (= pool-id (:owner_id item))
            (throw (ex-info (str "Not responsible for this item, responsible pool is "
                                 (:inventory_pool_name item))
                            {:status 422})))
          (throw (ex-info "Inventory code not found" {:status 404}))))))

(defn assert-valid-delegated-user!
  "Delegation: a member is required. Normal user: must be empty."
  [tx user-id delegated-user-id]
  (let [delegation? (-> (users/get-by-id tx user-id) :delegator_user_id some?)]
    (cond
      (and (not delegation?) delegated-user-id)
      (throw (ex-info "Delegated user must be empty for a normal user" {:status 422}))
      (and delegation?
           (or (nil? delegated-user-id)
               (not (users/delegated-user-of? tx delegated-user-id user-id))))
      (throw (ex-info "Delegated user is not a member of the delegation" {:status 422})))))

(defn- default-delegated-user-id
  "For a delegation: the order's delegated user, else the responsible user.
  Mirrors legacy Reservation before_validation."
  [tx user-id order-id]
  (when-let [delegator-id (:delegator_user_id (users/get-by-id tx user-id))]
    (or (when order-id
          (users/delegated-user-id tx {:order-id order-id}))
        delegator-id)))

(defn- insert!
  "Quantity 1; submitted when on an order, else approved (hand over)."
  [tx pool-id {:keys [order-id user-id start-date end-date]} record]
  (let [delegated-user-id (default-delegated-user-id tx user-id order-id)]
    (assert-valid-delegated-user! tx user-id delegated-user-id)
    (-> (sql/insert-into :reservations)
        (sql/values [(merge record
                            {:inventory_pool_id pool-id
                             :user_id user-id
                             :delegated_user_id delegated-user-id
                             :order_id order-id
                             :type (if (:option_id record) "OptionLine" "ItemLine")
                             :quantity 1
                             :start_date start-date
                             :end_date end-date
                             :status (if order-id "submitted" "approved")
                             :created_at [:now]
                             :updated_at [:now]})])
        (sql/returning :*)
        sql-format
        (->> (jdbc-query tx))
        first)))

(defn- assert-available-for-group-manager!
  "Group managers may not overbook: 422 unless `quantity` (default 1) of the
  model is available to the user over the period, `exclude-ids` not counted."
  [tx pool-id authenticated-entity
   {:keys [user-id start-date end-date quantity exclude-ids] :or {quantity 1}}
   model-id]
  (when (and model-id
             (not (lending-manager? pool-id authenticated-entity))
             (< (av/maximum-available-in-pool-and-period-summed-for-groups
                 tx model-id user-id start-date end-date pool-id exclude-ids)
                quantity))
    (throw (ex-info "Not available" {:status 422}))))

(defn create-for-model!
  [{{tx :tx pool-id :pool-id user :authenticated-entity} :request}
   {:keys [order-id model-id] :as args}
   _]
  (assert-order-submitted! tx pool-id order-id)
  (models/assert-lendable-in-pool! tx pool-id model-id)
  (assert-available-for-group-manager! tx pool-id user args model-id)
  (insert! tx pool-id args {:model_id model-id}))

(defn create-for-option!
  "No order -- options can't be added to one (DB constraint)."
  [{{tx :tx pool-id :pool-id} :request} {:keys [option-id] :as args} _]
  (assert-pool-option-exists! tx pool-id option-id)
  (insert! tx pool-id args {:option_id option-id}))

(defn create-by-inventory-code!
  "Reserves the item's model (item not assigned) or the option."
  [{{tx :tx pool-id :pool-id user :authenticated-entity} :request}
   {:keys [order-id inventory-code] :as args}
   _]
  (assert-order-submitted! tx pool-id order-id)
  (let [record (-> (resolve-inventory-code tx pool-id inventory-code)
                   (select-keys [:model_id :option_id]))]
    (when (and order-id (:option_id record))
      (throw (ex-info "Options cannot be added to an order" {:status 422})))
    (assert-available-for-group-manager! tx pool-id user args (:model_id record))
    (insert! tx pool-id args record)))

(def ^:private non-editable-statuses #{"rejected" "signed" "closed" "canceled"})

(defn get-in-pool
  "Fetches the pool's reservations by ids; 404 if any is missing."
  [tx pool-id ids]
  (when (empty? ids)
    (throw (ex-info "No reservation ids given" {:status 422})))
  (let [ids (distinct ids)
        rs (-> base-sqlmap
               (sql/where [:in :id ids])
               (sql/where [:= :inventory_pool_id pool-id])
               sql-format
               (->> (jdbc-query tx)))]
    (when (not= (count ids) (count rs))
      (throw (ex-info "Reservation not found" {:status 404})))
    rs))

(defn- get-editable
  "Like `get-in-pool`, plus 422 if any is in a non-editable status."
  [tx pool-id ids]
  (let [rs (get-in-pool tx pool-id ids)]
    (when (some (comp non-editable-statuses :status) rs)
      (throw (ex-info "Reservation is not editable" {:status 422})))
    rs))

(defn delete!
  [{{tx :tx pool-id :pool-id} :request} {:keys [ids]} _]
  (->> (get-editable tx pool-id ids)
       (assert-not-removing-all! tx))
  (let [ids (distinct ids)]
    (-> (sql/delete-from :reservations)
        (sql/where [:in :id ids])
        sql-format
        (->> (execute! tx)))
    ids))

(defn- get-of-submitted-order
  "Like `get-in-pool`, plus 422 unless all are submitted and of one order."
  [tx pool-id ids]
  (let [rs (get-in-pool tx pool-id ids)]
    (when (not-every? #(= "submitted" (:status %)) rs)
      (throw (ex-info "Reservation is not in submitted state" {:status 422})))
    (when (->> rs (map :order_id) distinct count (not= 1))
      (throw (ex-info "Reservations belong to different orders" {:status 422})))
    rs))

(defn- assert-valid-update! [reservations {:keys [start-date end-date quantity model-id]}]
  (when (t/before? end-date start-date)
    (throw (ex-info "End date must not be before start date" {:status 422})))
  (when quantity
    (when (< quantity 1)
      (throw (ex-info "Quantity must be at least 1" {:status 422})))
    (when-not (or model-id (->> reservations (map :model_id) distinct count (= 1)))
      (throw (ex-info "Quantity requires a single model" {:status 422})))))

(defn- resize!
  "Copies or deletes reservations (newest first) to reach `quantity`. Returns
  the resulting ids."
  [tx reservations quantity]
  (let [sorted (sort-by (juxt :created_at :id) reservations)
        [kept surplus] (split-at quantity sorted)
        missing (- quantity (count kept))
        added (when (pos? missing)
                (-> (sql/insert-into :reservations)
                    (sql/values (repeat missing
                                        (-> (first kept)
                                            (dissoc :id)
                                            (assoc :created_at [:now]
                                                   :updated_at [:now]))))
                    (sql/returning :id)
                    sql-format
                    (->> (jdbc-query tx))))]
    (when (seq surplus)
      (-> (sql/delete-from :reservations)
          (sql/where [:in :id (map :id surplus)])
          sql-format
          (->> (execute! tx))))
    (map :id (concat kept added))))

(defn update!
  "Changes period, model and total quantity of an order's reservations in
  place. For group managers the result must be available, the reservations'
  previous state not counted."
  [{{tx :tx pool-id :pool-id user :authenticated-entity} :request}
   {:keys [ids start-date end-date quantity model-id] :as args}
   _]
  (let [ids (distinct ids)
        reservations (get-of-submitted-order tx pool-id ids)]
    (assert-valid-update! reservations args)
    (when model-id
      (models/assert-lendable-in-pool! tx pool-id model-id))
    (doseq [[new-model-id rs] (group-by #(or model-id (:model_id %)) reservations)]
      (assert-available-for-group-manager!
       tx pool-id user
       {:user-id (:user_id (first rs))
        :start-date start-date
        :end-date end-date
        :quantity (or quantity (count rs))
        :exclude-ids ids}
       new-model-id))
    (let [updated (-> (sql/update :reservations)
                      (sql/set (cond-> {:start_date start-date
                                        :end_date end-date
                                        :updated_at [:now]}
                                 model-id (assoc :model_id model-id)))
                      (sql/where [:in :id ids])
                      (sql/returning :*)
                      sql-format
                      (->> (jdbc-query tx)))]
      (get-in-pool tx pool-id (if quantity
                                (resize! tx updated quantity)
                                ids)))))
