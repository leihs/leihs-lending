(ns leihs.lending.server.resources.items
  (:require
   [honey.sql :refer [format] :rename {format sql-format}]
   [honey.sql.helpers :as sql]
   [next.jdbc.sql :refer [query] :rename {query jdbc-query}]))

(def base-sqlmap
  (-> (sql/select :items.*)
      (sql/from :items)))

(defn get-one
  "By the parent's `item-id` (nil when no item is assigned)."
  [{{tx :tx} :request} _ {:keys [item-id]}]
  (when item-id
    (-> base-sqlmap
        (sql/where [:= :items.id item-id])
        sql-format
        (->> (jdbc-query tx))
        first)))

(defn where-lendable
  "Items the pool is responsible for, not retired and not inside a package --
  what legacy's add/swap model search offers."
  [sqlmap pool-id]
  (-> sqlmap
      (sql/where [:= :items.inventory_pool_id pool-id])
      (sql/where [:= :items.parent_id nil])
      (sql/where [:= :items.retired nil])))

(defn where-borrowable
  "Lendable items (see where-lendable) flagged as borrowable -- what the
  availability computation counts."
  [sqlmap pool-id]
  (-> sqlmap
      (where-lendable pool-id)
      (sql/where [:= :items.is_borrowable true])))

(defn children-by-parent-id
  "Item children (package contents) per parent item, keyed by parent_id,
  sorted by model name and inventory code."
  [tx item-ids]
  (-> base-sqlmap
      (sql/select [:models.name :model_name])
      (sql/join :models [:= :models.id :items.model_id])
      (sql/where [:in :items.parent_id item-ids])
      (sql/order-by :models.name :items.inventory_code)
      sql-format
      (->> (jdbc-query tx))
      (->> (group-by :parent_id))))

(defn get-by-inventory-code
  "Case-insensitive (codes are unique that way), across pools. Includes the
  responsible pool's name."
  [tx code]
  (-> base-sqlmap
      (sql/select [:inventory_pools.name :inventory_pool_name])
      (sql/join :inventory_pools [:= :inventory_pools.id :items.inventory_pool_id])
      (sql/where [:= [:lower :items.inventory_code] [:lower code]])
      sql-format
      (->> (jdbc-query tx))
      first))
