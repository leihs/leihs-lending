(ns leihs.lending.client.routes.data
  (:require
   ["~/i18n.config.js" :default i18n]
   [leihs.lending.client.lib.urql :refer [default-client run-query]]
   [promesa.core :as p]))

(def query
  "{
      currentUser {
        id
        availablePools {
          id
          name
          role
        }
        availableSubApps {
          key
          url
        }
        user {
          firstname
          lastname
          email
          login
          languageLocale
        }
        languageToUse {
          locale
        }
      }
      activeLanguages {
        name
        locale
        default
      }
      appSettings {
        logoDark
        logoLight
        externalBaseUrl
        localCurrencyString
      }
    }")

(defonce ^:private data* (atom nil))

(defn loader
  "Loads the root data. Keeps the promise for child loaders (see `pool-role`)."
  []
  (let [result (p/let [data (run-query default-client query nil)]
                 (when-let [locale (get-in data [:currentUser :languageToUse :locale])]
                   (.changeLanguage i18n locale))
                 data)]
    (reset! data* result)
    result))

(defn pool-role
  "Resolves to the caller's role in the pool. Child loaders run alongside the
  root loader, so they reuse its latest promise instead of its loader data."
  [pool-id]
  (p/let [data (or @data* (loader))]
    (->> data :currentUser :availablePools
         (some #(when (= pool-id (:id %)) (:role %))))))
