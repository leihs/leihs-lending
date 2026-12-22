(ns leihs.lending.client.loader
  (:require
   ["react-router" :as router]
   [leihs.lending.client.lib.roles :refer [group-manager?]]
   [leihs.lending.client.lib.utils :refer [jc]]
   [leihs.lending.client.lib.verification :as verification]
   [leihs.lending.client.routes.data :refer [pool-role] :rename {loader root-data-loader}]
   [promesa.core :as p]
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

(defn- orders-url [pool-id]
  (str "/lending/" pool-id "/orders"))

(defn pool-index
  "Daily view, orders for group managers."
  [route-data]
  (let [{:keys [pool-id]} (jc ^js (.-params route-data))]
    (p/let [role (pool-role pool-id)]
      (router/redirect (if (group-manager? role)
                         (orders-url pool-id)
                         (str "/lending/" pool-id "/daily"))))))

(defn daily-page
  "Group managers have no daily view: redirects to orders."
  [route-data]
  (let [{:keys [pool-id]} (jc ^js (.-params route-data))]
    (p/let [role (pool-role pool-id)]
      (when (group-manager? role)
        (router/redirect (orders-url pool-id))))))

(defn visits-page
  "Group managers have no visits: redirects to orders."
  [route-data]
  (let [{:keys [pool-id]} (jc ^js (.-params route-data))
        url (js/URL. (.. route-data -request -url))
        search-params (.-searchParams url)]
    (p/let [role (pool-role pool-id)]
      (if (group-manager? role)
        (router/redirect (orders-url pool-id))
        (visits-list-loader pool-id search-params)))))

(defn orders-page
  [route-data]
  (let [{:keys [pool-id]} (jc ^js (.-params route-data))
        url (js/URL. (.. route-data -request -url))
        search-params (.-searchParams url)]
    (p/let [role (pool-role pool-id)]
      (orders-list-loader pool-id search-params
                          (verification/default-levels (group-manager? role))))))

(defn contracts-page
  [route-data]
  (let [{:keys [pool-id]} (jc ^js (.-params route-data))
        url (js/URL. (.. route-data -request -url))
        search-params (.-searchParams url)]
    (p/let [role (pool-role pool-id)]
      (contracts-list-loader pool-id search-params
                             (verification/default-levels (group-manager? role))))))

(defn order-edit-page
  [route-data]
  (let [{:keys [pool-id order-id]} (jc ^js (.-params route-data))]
    (order-edit-loader pool-id order-id)))

(defn model-timeline-page
  [route-data]
  (let [{:keys [pool-id model-id]} (jc ^js (.-params route-data))]
    (model-timeline-loader pool-id model-id)))
