(ns leihs.lending.server.resources.shared.term-filter
  "Building blocks for filtering by a search term, word by word."
  (:require
   [honey.sql.helpers :as sql]))

(defn words [term]
  (some->> term (re-seq #"\S+")))

(defn word-in-any
  "Whether any of `cols` contains `word`, ignoring case."
  [cols word]
  (into [:or] (map (fn [col] [:ilike col (str "%" word "%")])) cols))

(defn where-words
  "Restricts `sqlmap` to rows where each word of `term` is in any of `cols`."
  [sqlmap cols term]
  (reduce #(sql/where %1 (word-in-any cols %2)) sqlmap (words term)))
