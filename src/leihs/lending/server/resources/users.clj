(ns leihs.lending.server.resources.users
  (:require
   [honey.sql :refer [format] :rename {format sql-format}]
   [com.walmartlabs.lacinia.executor :as executor]
   [com.walmartlabs.lacinia.selection :as selection]
   [honey.sql.helpers :as sql]
   [leihs.lending.server.resources.suspensions :as suspensions]
   [next.jdbc :refer [execute!]]
   [next.jdbc.sql :refer [query] :rename {query jdbc-query}]))

(def base-sqlmap
  (-> (sql/select :*)
      (sql/from :users)))

(defn get-by-id [tx id]
  (-> base-sqlmap
      (sql/where [:= :users/id id])
      sql-format
      (->> (jdbc-query tx))
      first))

(defn delegated-user-of?
  [tx user-id delegation-id]
  (-> (sql/select 1)
      (sql/from :delegations_users)
      (sql/where [:= :user_id user-id])
      (sql/where [:= :delegation_id delegation-id])
      sql-format
      (->> (jdbc-query tx))
      seq
      boolean))

(defn- enrich [tx pool-id user]
  (let [suspension (suspensions/active-for-user-in-pool tx (:id user) pool-id)]
    (assoc user
           :is_suspended (boolean suspension)
           :suspended_reason (:suspended_reason suspension))))

(defn delegated-user-id
  "First non-empty delegated user among the order's or contract's reservations."
  [tx {:keys [order-id contract-id]}]
  (-> (sql/select :delegated_user_id)
      (sql/from :reservations)
      (sql/where (if order-id
                   [:= :order_id order-id]
                   [:= :contract_id contract-id]))
      (sql/where [:!= :delegated_user_id nil])
      (sql/limit 1)
      sql-format
      (->> (jdbc-query tx))
      first
      :delegated_user_id))

(defn- field-name
  "Qualified name of the resolved field, e.g. `:Order/delegatedUser`."
  [context]
  (-> context
      executor/selection
      selection/field
      selection/qualified-name))

(defn get-one
  "By `id` arg; on Order/Contract `delegatedUser` the reservations' delegated
  user; else the parent's user or delegator."
  [{{tx :tx pool-id :pool-id} :request :as context} {:keys [id]}
   {parent-id :id :keys [user-id delegator-user-id]}]
  (when-let [user-id (case (field-name context)
                       :Order/delegatedUser
                       (delegated-user-id tx {:order-id parent-id})
                       :Contract/delegatedUser
                       (delegated-user-id tx {:contract-id parent-id})
                       (or id user-id delegator-user-id))]
    (some->> (get-by-id tx user-id)
             (enrich tx pool-id))))

(defn- delegation-members
  "Enabled members of the delegation; empty for normal users."
  [tx pool-id delegation-id]
  (-> base-sqlmap
      (sql/where [:exists
                  (-> (sql/select 1)
                      (sql/from :delegations_users)
                      (sql/where [:= :delegations_users.user_id :users/id])
                      (sql/where [:= :delegations_users.delegation_id
                                  delegation-id]))])
      (sql/where [:= :users/account_enabled true])
      (sql/order-by :users/lastname :users/firstname)
      sql-format
      (->> (jdbc-query tx))
      (->> (mapv #(enrich tx pool-id %)))))

(defn- search
  "Page of enabled users with access to the pool, by name, with total count."
  [tx pool-id {:keys [term page per-page]}]
  (let [page (or page 1)
        per-page (or per-page 20)
        rows (-> base-sqlmap
                 (sql/select [[:over [[:count :*] {}]] :total_count])
                 (sql/where [:= :users/account_enabled true])
                 (sql/where [:exists
                             (-> (sql/select 1)
                                 (sql/from :access_rights)
                                 (sql/where [:= :access_rights.user_id :users/id])
                                 (sql/where [:= :access_rights.inventory_pool_id pool-id]))])
                 (cond->
                  (seq term)
                   (sql/where [:or
                               [:ilike :users/firstname (str "%" term "%")]
                               [:ilike :users/lastname (str "%" term "%")]
                               [:ilike :users/login (str "%" term "%")]
                               [:ilike :users/badge_id (str "%" term "%")]]))
                 (sql/order-by :users/lastname :users/firstname :users/id)
                 (sql/limit per-page)
                 (sql/offset (* (dec page) per-page))
                 sql-format
                 (->> (jdbc-query tx)))]
    {:items (mapv #(enrich tx pool-id %) rows)
     :total-count (-> rows first :total_count (or 0))}))

(defn get-multiple
  "Members of the parent delegation, or a search over the pool's users."
  [{{tx :tx pool-id :pool-id} :request} args {:keys [id]}]
  (if id
    (delegation-members tx pool-id id)
    (search tx pool-id args)))

(defn get-current
  [{{tx :tx {user-id :id} :authenticated-entity} :request} _ _]
  (if-not user-id
    (throw (ex-info "Not authenticated" {:status 401}))
    {:id user-id
     :user-id user-id
     :user (get-by-id tx user-id)}))

(defn switch-language!
  [{{tx :tx {user-id :id} :authenticated-entity} :request} {:keys [locale]} _]
  (when-not user-id
    (throw (ex-info "Not authenticated" {:status 401})))
  (-> (sql/update :users)
      (sql/set {:language_locale locale})
      (sql/where [:= :id user-id])
      sql-format
      (->> (execute! tx)))
  {:id user-id
   :user-id user-id
   :user (get-by-id tx user-id)})
