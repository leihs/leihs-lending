(ns leihs.lending.client.routes
  (:require
   ["react-router" :as router]
   [leihs.lending.client.lib.utils :refer [cj]]
   [leihs.lending.client.components.loading :refer [loading-fallback]]
   [leihs.lending.client.loader :as loader]
   [leihs.lending.client.routes.debug.page :rename {page debug-page}]
   [leihs.lending.client.routes.error :rename {page error-page}]
   [leihs.lending.client.routes.layout :rename {layout root-layout}]
   [leihs.lending.client.routes.home.page :rename {page home-page}]
   [leihs.lending.client.routes.pools.layout :rename {layout pools-layout}]
   [leihs.lending.client.routes.pools.contracts.page :rename {page contracts-page}]
   [leihs.lending.client.routes.pools.daily.page :rename {page daily-page}]
   [leihs.lending.client.routes.pools.models.timeline.data :as timeline-data]
   [leihs.lending.client.routes.pools.models.timeline.page :rename {page model-timeline-page}]
   [leihs.lending.client.routes.pools.orders.page :rename {page orders-page}]
   [leihs.lending.client.routes.pools.orders.edit.page :rename {page order-edit-page}]
   [leihs.lending.client.routes.pools.visits.page :rename {page visits-page}]
   [leihs.lending.client.provider.pool-provider :refer [pool-provider]]
   [uix.core :as uix :refer [$]]))

(def routes
  (router/createBrowserRouter
   (cj
    [{:path "/lending/"
      :id "root"
      :element ($ root-layout)
      :errorElement ($ error-page)
      :hydrateFallbackElement ($ loading-fallback)
      :loader loader/root-layout

      :children
      [{:errorElement ($ error-page)
        :children
        [{:index true
          :element ($ home-page)}

         {:path "debug"
          :element ($ debug-page)}

         {:path "debug/error/:kind"
          :loader loader/debug-error}

         {:path ":pool-id/"
          :id "pool"
          :element ($ pool-provider)

          :children
          [{:element ($ pools-layout)
            :children
            [{:errorElement ($ error-page)
              :children
              [{:index true
                :loader loader/pool-index}

               {:path "daily"
                :loader loader/daily-page
                :element ($ daily-page)}

               {:path "orders"
                :children
                [{:index true
                  :loader loader/orders-page
                  :element ($ orders-page)}

                 {:path ":order-id"
                  :loader loader/order-edit-page
                  :element ($ order-edit-page)}]}

               {:path "visits"
                :loader loader/visits-page
                :element ($ visits-page)}

               {:path "contracts"
                :loader loader/contracts-page
                :element ($ contracts-page)}

               {:path "models/:model-id/timeline"
                :loader loader/model-timeline-page
                :shouldRevalidate timeline-data/should-revalidate
                :element ($ model-timeline-page)}]}]}]}

         {:path "*"
          :loader loader/not-found}]}]}

     {:path "*"
      :loader loader/not-found
      :errorElement ($ error-page)}])))
