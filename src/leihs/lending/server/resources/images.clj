(ns leihs.lending.server.resources.images
  (:require
   [honey.sql :refer [format] :rename {format sql-format}]
   [honey.sql.helpers :as sql]
   [leihs.core.resources.images.core :as images]
   [next.jdbc.sql :refer [query] :rename {query jdbc-query}]))

(defn data-url
  "Base64 data URL of the entity's (model or option) cover image (or its
  thumbnail) when a cover is set, else of any such image attached to the
  entity itself."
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
