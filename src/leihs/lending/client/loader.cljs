(ns leihs.lending.client.loader
  (:require
   [leihs.lending.client.lib.utils :refer [jc]]
   [leihs.lending.client.routes.data :rename {loader root-data-loader}]
   [leihs.lending.client.routes.debug.data :as debug-data]
   [leihs.lending.client.routes.pools.contracts.data :rename {list-loader contracts-list-loader}]
   [leihs.lending.client.routes.pools.models.timeline.data :rename {loader model-timeline-loader}]
   [leihs.lending.client.routes.pools.orders.data :rename {list-loader orders-list-loader}]
   [leihs.lending.client.routes.pools.orders.edit.data :rename {loader order-edit-loader}]
   [leihs.lending.client.routes.pools.visits.data :rename {list-loader visits-list-loader}]))

;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;
;; React Router loaders. Each loader builds its own urql client targeting the
;; URL it needs (pool-scoped or not), runs the query, and lets the client
;; get GC'd. Loaders and <pool-provider> don't share clients — the loader's
;; result reaches components via useRouteLoaderData, not urql's cache.
;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;

(defn not-found
  []
  (throw (js/Response. nil #js {:status 404})))

(defn debug-error
  "Throws the error named by the `:kind` route param, to test the error boundary."
  [route-data]
  (let [{:keys [kind]} (jc ^js (.-params route-data))]
    (throw (debug-data/error kind))))

(defn root-layout
  []
  (root-data-loader))

(defn visits-page
  [route-data]
  (let [{:keys [pool-id]} (jc ^js (.-params route-data))
        url (js/URL. (.. route-data -request -url))
        search-params (.-searchParams url)]
    (visits-list-loader pool-id search-params)))

(defn orders-page
  [route-data]
  (let [{:keys [pool-id]} (jc ^js (.-params route-data))
        url (js/URL. (.. route-data -request -url))
        search-params (.-searchParams url)]
    (orders-list-loader pool-id search-params)))

(defn contracts-page
  [route-data]
  (let [{:keys [pool-id]} (jc ^js (.-params route-data))
        url (js/URL. (.. route-data -request -url))
        search-params (.-searchParams url)]
    (contracts-list-loader pool-id search-params)))

(defn order-edit-page
  [route-data]
  (let [{:keys [pool-id order-id]} (jc ^js (.-params route-data))]
    (order-edit-loader pool-id order-id)))

(defn model-timeline-page
  [route-data]
  (let [{:keys [pool-id model-id]} (jc ^js (.-params route-data))]
    (model-timeline-loader pool-id model-id)))
