(ns leihs.lending.client.lib.urql
  (:require
   ["urql" :refer [createClient fetchExchange useQuery]]
   [leihs.lending.client.lib.csrf :as csrf]
   [leihs.lending.client.lib.utils :refer [jc cj]]
   [promesa.core :as p]))

(defn- fetch-options []
  (let [headers (cond-> {"Content-Type" "application/json"}
                  csrf/token
                  (assoc csrf/header-field-name csrf/token))]
    (cj {:credentials "same-origin"
         :method "POST"
         :headers headers})))

(defn- make-client
  "Builds a urql client targeting `url`. Use the pool-scoped form
   (e.g. `/lending/<pool-id>/graphql`) inside <pool-provider>; use the
   no-pool form for routes that aren't pool-scoped."
  [url]
  (createClient
   (cj {:url url
        :fetchOptions fetch-options
        :preferGetMethod false
        :exchanges [fetchExchange]})))

;; === PUBLIC ===

;; --- create and manage clients (global / per pool) ---

(def default-client
  "Client for routes outside any pool (sign-in flow, pool picker, profile)."
  (do (js/console.debug "urql initialize default-client")
      (make-client "/lending/graphql")))

(def ^:private pool-clients
  "Module-level cache of pool-id → urql client"
  (atom {}))

(defn make-pool-client
  "Returns the cached urql client for `pool-id`, creating it on first call.
   Subsequent calls with the same pool-id return the same JS instance, so
   loaders and React components share one client per pool."
  [pool-id]
  (or (get @pool-clients pool-id)
      (let [client (do (js/console.debug "urql make-pool-client" pool-id)
                       (make-client (str "/lending/" pool-id "/graphql")))]
        (swap! pool-clients assoc pool-id client)
        client)))

;; --- run queries/mutations on a given client ---

(defn run-query
  "Runs a urql query on the given client and resolves to a clj map of the
   response data. Throws the GraphQL/network error if one occurred so React
   Router routes it to the errorElement."
  [^js client query variables]
  (js/console.debug "urql run-query")
  (p/let [^js source (.query client query (cj (or variables {})))
          result (.toPromise source)]
    (when-let [error (.-error result)]
      (throw error))
    (jc (.-data result))))

(defn run-mutation
  "Runs a urql mutation on the given client and resolves to a clj map of the
   response data. Throws the GraphQL/network error if one occurred so React
   Router routes it to the errorElement."
  [^js client mutation variables]
  (js/console.debug "urql run-mutation")
  (p/let [^js source (.mutation client mutation (cj (or variables {})))
          result (.toPromise source)]
    (when-let [error (.-error result)]
      (throw error))
    (jc (.-data result))))

(defn error-status
  "Status code the backend attached to the first GraphQL error of a thrown
   urql error, nil for network errors and other failures."
  [^js error]
  (let [^js gql-error (some-> error .-graphQLErrors first)
        ^js extensions (some-> gql-error .-extensions)]
    (some-> extensions .-code)))

;; --- applying the client from the surrounding Provider ---

(defn use-lazy-query
  "urql's `useQuery`, run only while `enabled?` (e.g. once a popover opens).
   `opts` are merged into `useQuery`'s arguments (e.g. `:requestPolicy`).

   Returns a map:
   - `:data`      the result as clj data (may be the previous one while fetching)
   - `:ready?`    true once the query has resolved or failed
   - `:error?`    true if it failed
   - `:fetching?` true while a request is in flight
   - `:refetch!`  fn re-running the query, bypassing the cache"
  ([query variables enabled?]
   (use-lazy-query query variables enabled? nil))
  ([query variables enabled? opts]
   (let [[^js result reexecute] (useQuery (cj (merge {:query query
                                                      :variables variables
                                                      :pause (not enabled?)}
                                                     opts)))
         error? (some? (.-error result))]
     {:data (jc (.-data result))
      :error? error?
      :fetching? (boolean (.-fetching result))
      :ready? (or (some? (.-data result)) error?)
      :refetch! #(reexecute #js {:requestPolicy "network-only"})})))
