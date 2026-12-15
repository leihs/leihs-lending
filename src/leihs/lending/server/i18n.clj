(ns leihs.lending.server.i18n
  (:require
   [clojure.edn :as edn]
   [clojure.java.io :as io]
   [clojure.string :as str])
  (:import
   [java.time.format DateTimeFormatter]
   [java.util Locale]))

(def ^:private translations
  (-> "i18n/translations.edn" io/resource slurp edn/read-string))

(def ^:private fallback-locale :en-GB)

(defn t
  "Looks up key in resources/i18n/translations.edn for locale, falling back to
  :en-GB when the locale is missing and to the key's name when the whole key
  is missing. params are interpolated into {{placeholder}}
  spots, mirroring the frontend's i18next syntax."
  ([key locale] (t key locale {}))
  ([key locale params]
   (let [entry (get translations key)
         template (or (get entry (keyword locale))
                      (get entry fallback-locale)
                      (name key))]
     (reduce-kv (fn [s k v] (str/replace s (str "{{" (name k) "}}") (str v)))
                template
                params))))

(def ^:private formats
  "Date pattern and number delimiter/separator per locale, as in legacy's
  config/locales/*.yml."
  {:de-CH {:date "dd.MM.yyyy" :delimiter "'" :separator "."}
   :en-GB {:date "dd/MM/yyyy" :delimiter "," :separator "."}
   :en-US {:date "MM/dd/yyyy" :delimiter "," :separator "."}
   :es {:date "dd/MM/yyyy" :delimiter "." :separator ","}
   :fr-CH {:date "dd.MM.yyyy" :delimiter "'" :separator "."}
   :gsw-CH {:date "dd.MM.yyyy" :delimiter "'" :separator "."}})

(defn- locale-format [locale]
  (or (get formats (keyword locale)) (get formats fallback-locale)))

(def ^:private date-formatters
  (update-vals formats #(DateTimeFormatter/ofPattern (:date %))))

(defn format-date
  "Formats a LocalDate or LocalDateTime as a date in the locale's pattern."
  [date locale]
  (when date
    (.format (or (get date-formatters (keyword locale))
                 (get date-formatters fallback-locale))
             date)))

(defn- group-digits [int-str delimiter]
  (->> int-str
       reverse
       (partition-all 3)
       (map (fn [chunk] (apply str (reverse chunk))))
       reverse
       (str/join delimiter)))

(defn format-number
  "Formats n with two decimals and the locale's delimiter and separator."
  [n locale]
  (let [{:keys [delimiter separator]} (locale-format locale)
        [int-part dec-part] (str/split (String/format Locale/ROOT "%.2f" (to-array [(double n)])) #"\.")]
    (str (group-digits int-part delimiter) separator dec-part)))
