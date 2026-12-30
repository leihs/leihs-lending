(ns leihs.lending.server.resources.templates
  (:require
   [honey.sql :refer [format] :rename {format sql-format}]
   [honey.sql.helpers :as sql]
   [leihs.lending.server.resources.models :as models]
   [leihs.lending.server.resources.shared.term-filter :as term-filter]
   [next.jdbc.sql :refer [query] :rename {query jdbc-query}]))

(defn base-sqlmap
  "The pool's templates."
  [pool-id]
  (-> (sql/select :model_groups.id :model_groups.name)
      (sql/from :model_groups)
      (sql/where [:= :model_groups.type "Template"])
      (sql/where [:exists
                  (-> (sql/select 1)
                      (sql/from [:inventory_pools_model_groups :ipmg])
                      (sql/where [:= :ipmg.model_group_id :model_groups.id]
                                 [:= :ipmg.inventory_pool_id pool-id]))])))

(defn- assert-in-pool! [tx pool-id id]
  (when-not (-> (base-sqlmap pool-id)
                (sql/where [:= :model_groups.id id])
                sql-format
                (->> (jdbc-query tx))
                seq)
    (throw (ex-info "Template not found" {:status 404}))))

(defn get-lendable-lines
  "Model ids with quantity of the pool's template, by model name, limited to
  models lendable in the pool. 404 if the template is missing."
  [tx pool-id id]
  (assert-in-pool! tx pool-id id)
  (-> (sql/select :model_links.model_id :model_links.quantity)
      (sql/from :model_links)
      (sql/join :models [:= :models.id :model_links.model_id])
      (sql/where [:= :model_links.model_group_id id]
                 [:> :model_links.quantity 0])
      (models/where-lendable-in-pool pool-id)
      (sql/order-by :models.name :models.id)
      sql-format
      (->> (jdbc-query tx))))

(defn get-multiple
  "Page of the pool's templates, by name, with total count."
  [{{tx :tx pool-id :pool-id} :request}
   {:keys [term page per-page]}
   _]
  (let [page (or page 1)
        per-page (or per-page 20)
        rows (-> (base-sqlmap pool-id)
                 (sql/select [[:over [[:count :*] {}]] :total_count])
                 (term-filter/where-words [:model_groups.name] term)
                 (sql/order-by :model_groups.name :model_groups.id)
                 (sql/limit per-page)
                 (sql/offset (* (dec page) per-page))
                 sql-format
                 (->> (jdbc-query tx)))
        total-count (-> rows first :total_count (or 0))]
    {:items rows
     :total-count total-count
     :has-next-page (> total-count (* page per-page))}))
