(ns leihs.lending.server.resources.models
  (:require
   [clojure.string :as str]
   [honey.sql :refer [format] :rename {format sql-format}]
   [honey.sql.helpers :as sql]
   [java-time :as jt]
   [leihs.core.availability.core :as av]
   [leihs.core.resources.categories.descendents :as descendents]
   [leihs.lending.server.resources.images :as images]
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

(defn- borrowable-count-sqlmap
  "Number of borrowable items (see items/where-borrowable) of the model in the
  pool. `model-id` is a value or a column."
  [pool-id model-id]
  (-> (sql/select [[:count :*] :count])
      (sql/from [(-> items/base-sqlmap
                     (sql/where [:= :items.model_id model-id])
                     (items/where-borrowable pool-id))
                 :items])))

(defn get-borrowable-quantity
  "Borrowable items of the parent model in the pool. Ignores dates and
  reservations."
  [{{tx :tx pool-id :pool-id} :request} _ {model-id :id}]
  (-> (borrowable-count-sqlmap pool-id model-id)
      sql-format
      (->> (jdbc-query tx))
      first
      :count))

(defn get-thumbnail-url
  [{{tx :tx} :request} _ model]
  (images/data-url tx model true))

(defn get-image-url
  [{{tx :tx} :request} _ model]
  (images/data-url tx model false))

(defn- where-matches-term
  "Each word of the term occurs in manufacturer, product or version."
  [sqlmap term]
  (->> (str/split (str/trim (or term "")) #"\s+")
       (remove str/blank?)
       (reduce (fn [sqlmap token]
                 (sql/where sqlmap
                            [:ilike
                             [:concat_ws " " :models.manufacturer :models.product :models.version]
                             (str "%" token "%")]))
               sqlmap)))

(defn- lendable-sqlmap
  "Models lendable in the pool matching the filters, by name."
  [pool-id {:keys [term category-id]}]
  (-> base-sqlmap
      (where-lendable-in-pool pool-id)
      (cond-> category-id (where-in-category category-id))
      (where-matches-term term)
      (sql/order-by :models.name :models.id)))

(defn- get-page
  [tx pool-id args page per-page]
  (let [rows (-> (lendable-sqlmap pool-id args)
                 (sql/select [[:over [[:count :*] {}]] :total_count])
                 (sql/limit per-page)
                 (sql/offset (* (dec page) per-page))
                 sql-format
                 (->> (jdbc-query tx)))
        total-count (-> rows first :total_count (or 0))]
    {:items rows
     :total-count total-count
     :has-next-page (> total-count (* page per-page))}))

(defn- get-by-ids
  "Models in the order of `ids`."
  [tx ids]
  (if (empty? ids)
    []
    (let [models (-> base-sqlmap
                     (sql/where [:in :models.id ids])
                     sql-format
                     (->> (jdbc-query tx)))]
      (map (zipmap (map :id models) models) ids))))

(defn- get-candidate-ids
  "Ordered ids of the lendable models with at least `quantity` borrowable
  items, an upper limit for their availability."
  [tx pool-id args quantity]
  (-> (lendable-sqlmap pool-id args)
      (dissoc :select)
      (sql/select :models.id)
      (sql/where [:>= (borrowable-count-sqlmap pool-id :models.id) quantity])
      sql-format
      (->> (jdbc-query tx)
           (map :id))))

(defn- assert-available-for! [{:keys [start-date end-date quantity]}]
  (when (jt/before? end-date start-date)
    (throw (ex-info "endDate must not be before startDate" {:status 422})))
  (when (< quantity 1)
    (throw (ex-info "quantity must be at least 1" {:status 422}))))

(defn- get-available-page
  "Checks the candidates one by one, until the page is full and one more
  available model is found."
  [tx pool-id
   {{:keys [start-date end-date user-id quantity] :as available-for} :available-for
    :as args}
   page per-page]
  (assert-available-for! available-for)
  (let [available? #(>= (av/maximum-available-in-pool-and-period-summed-for-groups
                         tx % user-id start-date end-date pool-id)
                        quantity)
        ids (into []
                  (comp (filter available?)
                        (drop (* (dec page) per-page))
                        (take (inc per-page)))
                  (get-candidate-ids tx pool-id args quantity))]
    {:items (get-by-ids tx (take per-page ids))
     :total-count nil
     :has-next-page (> (count ids) per-page)}))

(defn get-multiple
  "Page of models lendable in the pool, by name, with total count. With
  `available-for` only those available to the user, without total count."
  [{{tx :tx pool-id :pool-id} :request}
   {:keys [page per-page available-for] :as args}
   _]
  (let [get-page* (if available-for get-available-page get-page)]
    (get-page* tx pool-id args (or page 1) (or per-page 20))))
