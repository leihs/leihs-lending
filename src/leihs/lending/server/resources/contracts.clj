(ns leihs.lending.server.resources.contracts
  (:require
   [clojure.string :as str]
   [honey.sql :refer [format] :rename {format sql-format}]
   [honey.sql.helpers :as sql]
   [leihs.lending.server.middlewares.authorize :refer [lending-manager?]]
   [leihs.lending.server.resources.entitlement-groups.verification :as verification]
   [next.jdbc.sql :refer [query] :rename {query jdbc-query}]))

(def to-be-verified-expr
  (verification/user-and-model-expr [:= :r.contract_id :contracts.id]))

(def quantity-expr
  {:select [[[:coalesce [:sum :r.quantity] 0]]]
   :from [[:reservations :r]]
   :where [:= :r.contract_id :contracts.id]})

(def max-duration-expr
  {:select [[[:max [:+ [:- :r.end_date :r.start_date] 1]]]]
   :from [[:reservations :r]]
   :where [:= :r.contract_id :contracts.id]})

(defn base-sqlmap [pool-id]
  (-> (sql/select :contracts.id
                  :contracts.compact_id
                  :contracts.note
                  :contracts.purpose
                  [[:upper :contracts.state] :state]
                  :contracts.created_at
                  :contracts.updated_at
                  :contracts.user_id
                  [:contracts.id :contract_id]
                  [[:over [[:count :*] {}]] :total_count]
                  [to-be-verified-expr :to_be_verified]
                  [quantity-expr :quantity]
                  [max-duration-expr :max_duration])
      (sql/from :contracts)
      (sql/where [:= :contracts.inventory_pool_id pool-id])
      (sql/order-by [:contracts.created_at :desc] [:contracts.id :asc])))

(defn- ilike-any [cols pattern]
  (into [:or] (map (fn [col] [:ilike col pattern])) cols))

(defn- ids-matching [table cols pattern]
  (-> (sql/select :id)
      (sql/from table)
      (sql/where (ilike-any cols pattern))))

(defn- ids-matching-word
  "Ids of the pool's contracts matching one search word by the contract, its
  reservations' users, delegated users, models, options, items or orders (as
  legacy)."
  [pool-id word]
  (let [pattern (str "%" word "%")
        users (ids-matching :users [:login :firstname :lastname :badge_id] pattern)
        by-reservation (fn [[fk ids]]
                         (-> (sql/select :reservations.contract_id)
                             (sql/from :reservations)
                             (sql/where [:= :reservations.inventory_pool_id pool-id]
                                        [:!= :reservations.contract_id nil]
                                        [:in fk ids])))]
    {:union-all
     (into [(-> (ids-matching :contracts [:compact_id :purpose :note] pattern)
                (sql/where [:= :inventory_pool_id pool-id]))]
           (map by-reservation)
           [[:reservations.user_id users]
            [:reservations.delegated_user_id users]
            [:reservations.model_id
             (ids-matching :models [:manufacturer :product :version] pattern)]
            [:reservations.option_id
             (ids-matching :options [:product :version] pattern)]
            [:reservations.item_id
             (ids-matching :items [:inventory_code] pattern)]
            [:reservations.order_id
             (ids-matching :orders [:purpose] pattern)]])}))

(defn- words-cond
  "Whether the contract matches every one of `words`."
  [pool-id words]
  [:in :contracts.id
   {:intersect (for [word words]
                 {:nest (ids-matching-word pool-id word)})}])

(defn apply-filters
  [sqlmap pool-id {:keys [state term verification start-date end-date lending-manager?]}]
  (let [words (some->> term (re-seq #"\S+"))]
    (cond-> (verification/where-levels
             sqlmap verification lending-manager?
             (verification/user-cond pool-id :contracts.user_id)
             (verification/user-and-model-cond pool-id :contracts.id :r.contract_id))
      state (sql/where [:= :contracts.state (str/lower-case (name state))])
      (seq words) (sql/where (words-cond pool-id words))
      start-date (sql/where [:>= :contracts.created_at start-date])
      end-date (sql/where [:< :contracts.created_at (.plusDays end-date 1)]))))

(defn get-by-id
  "The pool's contract, nil if missing or in another pool."
  [tx pool-id id]
  (-> (base-sqlmap pool-id)
      (sql/where [:= :contracts.id id])
      sql-format
      (->> (jdbc-query tx))
      first))

(defn get-one
  "The pool's contract; 404 if missing or in another pool."
  [{{tx :tx pool-id :pool-id} :request} {:keys [id]} _]
  (or (get-by-id tx pool-id id)
      (throw (ex-info "Contract not found" {:status 404}))))

(defn get-multiple
  [{{tx :tx pool-id :pool-id user :authenticated-entity} :request}
   {:keys [state term verification start-date end-date page per-page]}
   _]
  (let [rows (-> (base-sqlmap pool-id)
                 (apply-filters pool-id {:state state :term term :verification verification
                                         :start-date start-date :end-date end-date
                                         :lending-manager? (lending-manager? pool-id user)})
                 (sql/limit (or per-page 10))
                 (sql/offset (* (dec (or page 1)) (or per-page 10)))
                 sql-format
                 (->> (jdbc-query tx)))]
    {:items rows
     :total-count (-> rows first :total_count (or 0))}))
