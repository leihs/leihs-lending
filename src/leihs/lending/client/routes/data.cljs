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
(defonce ^:private pools* (atom nil))

(defn loader
  "Loads the root data. Keeps the promise and the pools for child loaders
  (see `pool-role`)."
  []
  (let [result (p/let [data (run-query default-client query nil)]
                 (when-let [locale (get-in data [:currentUser :languageToUse :locale])]
                   (.changeLanguage i18n locale))
                 (reset! pools* (get-in data [:currentUser :availablePools]))
                 data)]
    (reset! data* result)
    result))

(defn pool-role
  "Resolves to the caller's role in the pool. Uses the last loaded pools, so
  child loaders need not wait for the root loader to revalidate; awaits the
  root loader's promise on first load."
  [pool-id]
  (p/let [pools (or @pools*
                    (p/then (or @data* (loader))
                            #(get-in % [:currentUser :availablePools])))]
    (some #(when (= pool-id (:id %)) (:role %)) pools)))
