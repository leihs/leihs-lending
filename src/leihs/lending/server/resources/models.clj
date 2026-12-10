(ns leihs.lending.server.resources.models
  (:require
   [clojure.string :as str]
   [honey.sql :refer [format] :rename {format sql-format}]
   [honey.sql.helpers :as sql]
   [leihs.core.resources.categories.descendents :as descendents]
   [leihs.core.resources.images.core :as images]
   [leihs.lending.server.resources.items :as items]
   [next.jdbc.sql :refer [query] :rename {query jdbc-query}]))

(def base-sqlmap
  (-> (sql/select :*)
      (sql/from :models)))

(defn where-lendable-in-pool
  "Models with at least one lendable item (see items/where-lendable)."
  [sqlmap pool-id]
  (sql/where sqlmap [:exists
                     (-> items/base-sqlmap
                         (sql/where [:= :items.model_id :models.id])
                         (items/where-lendable pool-id))]))

(defn- where-in-category
  "Models linked to the category or any of its descendants."
  [sqlmap category-id]
  (sql/where sqlmap [:exists
                     (-> (sql/select 1)
                         (sql/from :model_links)
                         (sql/where [:= :model_links.model_id :models.id]
                                    [:or
                                     [:= :model_links.model_group_id category-id]
                                     [:in :model_links.model_group_id
                                      (descendents/descendent-ids-sqlmap category-id)]]))]))

(defn assert-lendable-in-pool! [tx pool-id model-id]
  (when-not (-> base-sqlmap
                (sql/where [:= :models.id model-id])
                (where-lendable-in-pool pool-id)
                sql-format
                (->> (jdbc-query tx))
                seq)
    (throw (ex-info "Model not available in this pool" {:status 422}))))

(defn get-one
  "By `id` arg (top-level query, 404 when missing) or by the parent's
  `model-id` (nil for option lines)."
  [{{tx :tx} :request} {:keys [id]} {:keys [model-id]}]
  (when-let [model-id (or id model-id)]
    (or (-> base-sqlmap
            (sql/where [:= :models.id model-id])
            sql-format
            (->> (jdbc-query tx))
            first)
        (when id (throw (ex-info "Model not found" {:status 404}))))))

(defn get-borrowable-quantity
  "Borrowable items (see items/where-borrowable) of the parent model in the
  pool. Ignores dates and reservations."
  [{{tx :tx pool-id :pool-id} :request} _ {model-id :id}]
  (-> (sql/select [[:count :*] :count])
      (sql/from [(-> items/base-sqlmap
                     (sql/where [:= :items.model_id model-id])
                     (items/where-borrowable pool-id))
                 :items])
      sql-format
      (->> (jdbc-query tx))
      first
      :count))

(defn- image-data-url
  "Base64 data URL of the model's cover image (or its thumbnail) when a cover is
  set, else of any such image attached to the model itself."
  [tx {:keys [id cover-image-id]} thumbnail?]
  (some-> (-> (sql/select :images.content)
              (sql/from :images)
              (sql/where [:= :images.thumbnail thumbnail?])
              (sql/where (if cover-image-id
                           [:or
                            [:= :images.id cover-image-id]
                            [:= :images.parent_id cover-image-id]]
                           [:= :images.target_id id]))
              (sql/limit 1)
              sql-format
              (->> (jdbc-query tx))
              first
              :content)
          images/prefix-with-data-url))

(defn get-thumbnail-url
  [{{tx :tx} :request} _ model]
  (image-data-url tx model true))

(defn get-image-url
  [{{tx :tx} :request} _ model]
  (image-data-url tx model false))

(defn get-multiple
  "Page of models lendable in the pool, by name, with total count."
  [{{tx :tx pool-id :pool-id} :request}
   {:keys [term category-id page per-page]}
   _]
  (let [page (or page 1)
        per-page (or per-page 20)
        rows (-> base-sqlmap
                 (sql/select [[:over [[:count :*] {}]] :total_count])
                 (where-lendable-in-pool pool-id)
                 (cond-> category-id (where-in-category category-id))
                 (as-> sqlmap
                       (reduce (fn [sqlmap token]
                                 (sql/where sqlmap
                                            [:ilike
                                             [:concat_ws " " :models.manufacturer :models.product :models.version]
                                             (str "%" token "%")]))
                               sqlmap
                               (remove str/blank? (str/split (str/trim (or term "")) #"\s+"))))
                 (sql/order-by :models.name :models.id)
                 (sql/limit per-page)
                 (sql/offset (* (dec page) per-page))
                 sql-format
                 (->> (jdbc-query tx)))]
    {:items rows
     :total-count (-> rows first :total_count (or 0))}))
