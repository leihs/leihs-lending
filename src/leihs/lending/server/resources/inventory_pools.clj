(ns leihs.lending.server.resources.inventory-pools
  (:require
   [honey.sql :refer [format] :rename {format sql-format}]
   [honey.sql.helpers :as sql]
   [clojure.string :as str]
   [leihs.core.user.permissions :refer [managed-inventory-pools]]
   [leihs.lending.server.middlewares.authorize :refer [pool-role]]
   [next.jdbc.sql :refer [query] :rename {query jdbc-query}]))

(def base-sqlmap
  (-> (sql/select :*)
      (sql/from :inventory_pools)))

(defn get-by-id [tx id]
  (-> base-sqlmap
      (sql/where [:= :id id])
      sql-format
      (->> (jdbc-query tx))
      first))

(defn get-available-pools
  "Pools the caller manages, each with the caller's highest role in it."
  [{{tx :tx :keys [authenticated-entity]} :request} _ _]
  (->> (managed-inventory-pools tx authenticated-entity)
       (map #(assoc % :role (-> (pool-role (:id %) authenticated-entity)
                                str/upper-case
                                keyword)))))
