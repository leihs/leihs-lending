(ns leihs.lending.server.resources.orders
  (:require
   [clojure.string :as str]
   [honey.sql :refer [format] :rename {format sql-format}]
   [honey.sql.helpers :as sql]
   [java-time :as t]
   [leihs.core.availability.changes :refer [local-date]]
   [leihs.core.availability.core :as av]
   [leihs.core.availability.pool :as pool]
   [leihs.core.db :as db]
   [leihs.core.mails :refer [log-mail-failure]]
   [leihs.core.time-zone :as tz]
   [leihs.lending.server.mails :as mails]
   [leihs.lending.server.middlewares.authorize :refer [lending-manager?]]
   [leihs.lending.server.resources.entitlement-groups.verification :as verification]
   [leihs.lending.server.resources.reservations :as res]
   [leihs.lending.server.resources.shared.term-filter :as term-filter]
   [next.jdbc :refer [execute!] :as jdbc]
   [next.jdbc.sql :refer [query] :rename {query jdbc-query}]))

(def to-be-verified-expr
  (verification/user-and-model-expr [:= :r.order_id :orders.id]))

(defn base-sqlmap [pool-id]
  (-> (sql/select :orders.id
                  :orders.user_id
                  :orders.purpose
                  [[:upper :orders.state] :state]
                  :orders.reject_reason
                  :orders.created_at
                  :orders.updated_at
                  [[:over [[:first_value :orders.created_at]
                           {:partition-by [:orders.user_id]
                            :order-by [[:orders.created_at :desc]]}]]
                   :newest_created_at_per_user]
                  [(-> (sql/select [[:min :reservations.start_date] :v])
                       (sql/from :reservations)
                       (sql/where [:= :reservations.order_id :orders.id]))
                   :start_date]
                  [(-> (sql/select [[:max :reservations.end_date] :v])
                       (sql/from :reservations)
                       (sql/where [:= :reservations.order_id :orders.id]))
                   :end_date]
                  [[:over [[:count :*] {}]] :total_count]
                  [to-be-verified-expr :to_be_verified])
      (sql/from :orders)
      (sql/join [:users :u] [:= :u.id :orders.user_id])
      (sql/where [:= :orders.inventory_pool_id pool-id])
      (sql/where [:!= :orders.state "canceled"])
      (sql/where [:exists
                  (-> (sql/select 1)
                      (sql/from :reservations)
                      (sql/where [:= :reservations.order_id :orders.id])
                      (sql/where [:= :reservations.contract_id nil]))])
      (sql/order-by [:newest_created_at_per_user :desc]
                    [:orders.user_id :asc]
                    [:orders.created_at :desc])))

(defn apply-filters
  [sqlmap pool-id {:keys [states start-date end-date term verification lending-manager?]}]
  (cond-> (verification/where-levels
           sqlmap verification lending-manager?
           (verification/user-cond pool-id :orders.user_id)
           (verification/user-and-model-cond pool-id :orders.id :r.order_id))
    (seq states) (sql/where [:in :orders.state (map (comp str/lower-case name) states)])
    start-date (sql/where [:>= :orders.created_at start-date])
    end-date (sql/where [:< :orders.created_at (.plusDays end-date 1)])
    term (term-filter/where-words
          [:u.firstname :u.lastname :u.login :u.badge_id :orders.purpose]
          term)))

(defn get-multiple
  [{{tx :tx pool-id :pool-id user :authenticated-entity} :request}
   {:keys [states start-date end-date term verification page per-page]}
   _]
  (let [rows (-> (base-sqlmap pool-id)
                 (apply-filters pool-id {:states states
                                         :start-date start-date
                                         :end-date end-date
                                         :term term
                                         :verification verification
                                         :lending-manager? (lending-manager? pool-id user)})
                 (sql/limit (or per-page 10))
                 (sql/offset (* (dec (or page 1)) (or per-page 10)))
                 sql-format
                 (->> (jdbc-query tx)))]
    {:items rows
     :total-count (-> rows first :total_count (or 0))}))

(defn get-by-id
  "The pool's order, nil if missing or in another pool."
  [tx pool-id id]
  (-> (sql/select :orders.id
                  :orders.user_id
                  :orders.inventory_pool_id
                  :orders.purpose
                  [[:upper :orders.state] :state]
                  :orders.reject_reason
                  :orders.created_at
                  :orders.updated_at
                  [to-be-verified-expr :to_be_verified])
      (sql/from :orders)
      (sql/where [:= :orders.id id])
      (sql/where [:= :orders.inventory_pool_id pool-id])
      sql-format
      (->> (jdbc-query tx))
      first))

(defn get-in-pool
  "The pool's order; 404 if missing or in another pool."
  [tx pool-id id]
  (or (get-by-id tx pool-id id)
      (throw (ex-info "Order not found" {:status 404}))))

(defn get-one
  [{{tx :tx pool-id :pool-id} :request} {:keys [id]} _]
  (get-in-pool tx pool-id id))

(defn contact-details-for-contract
  "Distinct, non-blank customer_orders.contact_details reachable from a
  contract's reservations (reservations -> orders -> customer_orders), oldest
  customer order first."
  [tx contract-id]
  (->> (-> (sql/select [:customer_orders.contact_details :contact_details])
           (sql/from :customer_orders)
           (sql/join :orders [:= :orders.customer_order_id :customer_orders.id])
           (sql/join :reservations [:= :reservations.order_id :orders.id])
           (sql/where [:= :reservations.contract_id contract-id])
           (sql/where [:!= :customer_orders.contact_details nil])
           (sql/group-by :customer_orders.contact_details)
           (sql/order-by [[:min :customer_orders.created_at]])
           sql-format
           (->> (jdbc-query tx)))
       (map :contact_details)
       (remove str/blank?)))

(defn- assert-submitted!
  "Order must belong to the pool (404) and be in submitted state (422)."
  [tx pool-id id]
  (when (not= "SUBMITTED" (:state (get-in-pool tx pool-id id)))
    (throw (ex-info "Order is not in submitted state" {:status 422}))))

(defn- suspended-in-order-pool?
  "Whether a user matching `user-cond` is suspended in the order's pool."
  [tx id user-cond]
  (-> (sql/select
       [[:exists
         (-> (sql/select 1)
             (sql/from :suspensions)
             (sql/join :orders [:= :orders.inventory_pool_id :suspensions.inventory_pool_id])
             (sql/where [:= :orders.id id])
             (sql/where [:>= :suspensions.suspended_until (tz/today tx)])
             (sql/where user-cond))]
        :suspended])
      sql-format
      (->> (jdbc-query tx))
      first
      :suspended))

(defn- user-suspended? [tx id]
  (suspended-in-order-pool? tx id [:= :suspensions.user_id :orders.user_id]))

(defn- delegated-user-suspended? [tx id]
  (suspended-in-order-pool?
   tx id
   [:in :suspensions.user_id
    (-> (sql/select :reservations.delegated_user_id)
        (sql/from :reservations)
        (sql/where [:= :reservations.order_id id])
        (sql/where [:!= :reservations.delegated_user_id nil]))]))

(defn reject!
  [{{tx :tx pool-id :pool-id} :request} {:keys [id reason]} _]
  (assert-submitted! tx pool-id id)
  (-> (sql/update :orders)
      (sql/set {:state "rejected" :reject_reason reason})
      (sql/where [:= :orders.id id])
      sql-format
      (->> (execute! tx)))
  (-> (sql/update :reservations)
      (sql/set {:status "rejected"})
      (sql/where [:= :reservations.order_id id])
      (sql/where [:= :reservations.contract_id nil])
      sql-format
      (->> (execute! tx)))
  (get-by-id tx pool-id id))

(defn- all-reservations-expired? [tx id]
  (let [today (tz/today tx)
        reservations (res/get-for-open-order tx id)]
    (and (seq reservations)
         (every? #(t/before? (local-date (:end_date %)) today)
                 reservations))))

(defn- any-pool-closed? [tx id]
  (some (fn [r]
          (let [pool-id (:inventory_pool_id r)
                workdays (pool/get-workdays tx pool-id)
                holidays (pool/get-holidays tx pool-id)
                pool-data (merge workdays {:holidays holidays})]
            (or (pool/close-time? (:start_date r) pool-data)
                (pool/close-time? (:end_date r) pool-data))))
        (res/get-for-open-order tx id)))

(defn- any-unavailable? [tx pool-id id]
  (let [order (get-by-id tx pool-id id)
        user-id (:user_id order)
        today (tz/today tx)]
    (some (fn [r]
            (and (t/before? today (local-date (:end_date r)))
                 (< (av/maximum-available-in-pool-and-period-summed-for-groups
                     tx (:model_id r) user-id
                     (:start_date r) (:end_date r)
                     (:inventory_pool_id r)
                     [(:id r)])
                    (:quantity r))))
          (res/get-for-open-order tx id))))

(defn approval-blockers
  "Conditions that block approving the order: `:NOT_SUBMITTED` and
  `:EXPIRED` always, the others unless forced."
  [{{tx :tx pool-id :pool-id} :request} _ {:keys [id state]}]
  (if (= state "SUBMITTED")
    (cond-> []
      (all-reservations-expired? tx id) (conj :EXPIRED)
      (user-suspended? tx id) (conj :SUSPENDED_USER)
      (delegated-user-suspended? tx id) (conj :SUSPENDED_DELEGATED_USER)
      (any-pool-closed? tx id) (conj :POOL_CLOSED)
      (any-unavailable? tx pool-id id) (conj :UNAVAILABLE))
    [:NOT_SUBMITTED]))

(defn update-purpose!
  [{{tx :tx pool-id :pool-id} :request} {:keys [id purpose]} _]
  (assert-submitted! tx pool-id id)
  (-> (sql/update :orders)
      (sql/set {:purpose purpose})
      (sql/where [:= :orders.id id])
      sql-format
      (->> (execute! tx)))
  (get-by-id tx pool-id id))

(defn- assert-valid-new-user! [tx pool-id user-id]
  (let [row (-> (sql/select
                 [[:exists
                   (-> (sql/select 1)
                       (sql/from :users)
                       (sql/where [:= :users.id user-id])
                       (sql/where [:= :users.account_enabled true]))]
                  :enabled]
                 [[:exists
                   (-> (sql/select 1)
                       (sql/from :access_rights)
                       (sql/where [:= :access_rights.user_id user-id])
                       (sql/where [:= :access_rights.inventory_pool_id pool-id]))]
                  :has_access])
                sql-format
                (->> (jdbc-query tx))
                first)]
    (when-not (:enabled row)
      (throw (ex-info "User is deactivated" {:status 422})))
    (when-not (:has_access row)
      (throw (ex-info "User does not have access to this pool" {:status 422})))))

(defn- get-customer-order-id [tx order-id]
  (-> (sql/select :customer_order_id)
      (sql/from :orders)
      (sql/where [:= :id order-id])
      sql-format
      (->> (jdbc-query tx))
      first
      :customer_order_id))

(defn- customer-order-order-count [tx customer-order-id]
  (-> (sql/select [[:count :*] :count])
      (sql/from :orders)
      (sql/where [:= :customer_order_id customer-order-id])
      sql-format
      (->> (jdbc-query tx))
      first
      :count))

(defn- fork-customer-order! [tx user-id purpose]
  (-> (sql/insert-into :customer_orders)
      (sql/values [{:user_id user-id :purpose purpose :title purpose}])
      (sql/returning :id)
      sql-format
      (->> (jdbc-query tx))
      first
      :id))

(defn swap-user!
  [{{tx :tx pool-id :pool-id} :request} {:keys [id user-id delegated-user-id]} _]
  (assert-submitted! tx pool-id id)
  (assert-valid-new-user! tx pool-id user-id)
  (res/assert-valid-delegated-user! tx user-id delegated-user-id)
  (let [order (get-by-id tx pool-id id)
        customer-order-id (get-customer-order-id tx id)]
    (-> (sql/update :reservations)
        (sql/set {:user_id user-id :delegated_user_id delegated-user-id})
        (sql/where [:= :reservations.order_id id])
        (sql/where [:= :reservations.contract_id nil])
        sql-format
        (->> (execute! tx)))
    (if (= 1 (customer-order-order-count tx customer-order-id))
      (do
        (-> (sql/update :orders)
            (sql/set {:user_id user-id})
            (sql/where [:= :orders.id id])
            sql-format
            (->> (execute! tx)))
        (-> (sql/update :customer_orders)
            (sql/set {:user_id user-id})
            (sql/where [:= :customer_orders.id customer-order-id])
            sql-format
            (->> (execute! tx))))
      (let [new-customer-order-id (fork-customer-order! tx user-id (:purpose order))]
        (-> (sql/update :orders)
            (sql/set {:user_id user-id :customer_order_id new-customer-order-id})
            (sql/where [:= :orders.id id])
            sql-format
            (->> (execute! tx))))))
  (get-by-id tx pool-id id))

(defn approve!
  [{{tx :tx pool-id :pool-id user :authenticated-entity} :request} {:keys [id force comment]} _]
  (when (and force (not (lending-manager? pool-id user)))
    (throw (ex-info "Only lending managers may force approval" {:status 403})))
  (assert-submitted! tx pool-id id)
  (when (all-reservations-expired? tx id)
    (throw (ex-info "All reservations have already ended" {:status 422})))
  (when (and (not force) (or (user-suspended? tx id) (delegated-user-suspended? tx id)))
    (throw (ex-info "A suspended user is associated with this order" {:status 422})))
  (when (and (not force) (any-pool-closed? tx id))
    (throw (ex-info "Pool is closed on reservation start or end date" {:status 422})))
  (when (and (not force) (any-unavailable? tx pool-id id))
    (throw (ex-info "Some reservations are not available" {:status 422})))
  (-> (sql/update :orders)
      (sql/set {:state "approved"})
      (sql/where [:= :orders.id id])
      sql-format
      (->> (execute! tx)))
  (-> (sql/update :reservations)
      (sql/set {:status "approved"})
      (sql/where [:= :reservations.order_id id])
      (sql/where [:= :reservations.contract_id nil])
      sql-format
      (->> (execute! tx)))
  (let [order (get-by-id tx pool-id id)]
    (try
      (jdbc/with-transaction+options [mail-tx (db/get-ds)]
        (mails/send-approved mail-tx order comment))
      (catch Exception e
        (log-mail-failure (:user_id order) e)))
    order))

