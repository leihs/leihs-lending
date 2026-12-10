(ns leihs.lending.server.resources.categories
  (:require
   [honey.sql :refer [format] :rename {format sql-format}]
   [honey.sql.helpers :as sql]
   [leihs.core.resources.categories.filter :as filter]
   [leihs.core.resources.categories.tree :as tree]
   [leihs.lending.server.resources.models :as models]
   [next.jdbc.sql :refer [query] :rename {query jdbc-query}]))

(defn- ids-with-lendable-models
  "Ids of categories directly linked to a model lendable in the pool."
  [tx pool-id]
  (-> (sql/select-distinct :model_links.model_group_id)
      (sql/from :model_links)
      (sql/where [:exists
                  (-> models/base-sqlmap
                      (sql/where [:= :models.id :model_links.model_id])
                      (models/where-lendable-in-pool pool-id))])
      sql-format
      (->> (jdbc-query tx))
      (->> (into #{} (map :model_group_id)))))

(defn- ->node
  "Tree node with the link label (if any) as name, children sorted by name."
  [{:keys [category_id name metadata children]}]
  {:id category_id
   :name (or (:label metadata) name)
   :children (->> children
                  (map ->node)
                  (sort-by :name))})

(defn get-multiple
  "Category tree (roots with nested children), limited to categories having
  models lendable in the pool, directly or via descendants."
  [{{tx :tx pool-id :pool-id} :request} _ _]
  (let [ids (ids-with-lendable-models tx pool-id)]
    (->> (tree/tree tx
                    :with-metadata true
                    :exclude [:image_url :thumbnail_url
                              :models_count :is_deletable])
         (map ->node)
         (filter/deep-filter #(contains? ids (:id %))))))
