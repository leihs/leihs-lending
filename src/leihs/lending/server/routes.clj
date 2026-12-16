(ns leihs.lending.server.routes
  (:require
   [leihs.lending.server.graphiql :as graphiql]
   [leihs.lending.server.graphql :as graphql]
   [leihs.lending.server.home :as home]
   [leihs.lending.server.html.contracts :as html-contracts]
   [leihs.lending.server.html.picking-lists :as html-picking-lists]
   [leihs.lending.server.html.value-lists :as html-value-lists]
   [leihs.lending.server.middlewares.authorize :as authorize]
   [leihs.lending.server.middlewares.path-coercion :as path-coercion]
   [leihs.lending.server.middlewares.pool-id :as pool-id]
   [leihs.lending.server.sign-in :as sign-in]
   [reitit.coercion.malli :as malli-coercion]
   [reitit.ring :as reitit-ring]
   [reitit.ring.coercion :as coercion]))

(def ^:private not-found
  {:status 404
   :headers {"Content-Type" "text/plain"}
   :body "Not Found"})

(def routes
  [["/sign-in"
    {:get {:handler sign-in/get-handler}
     :post {:handler sign-in/post-handler}}]
   ["/sign-out"
    {:post {:handler home/sign-out-handler}}]
   ["/lending/graphql"
    {:post {:handler #(graphql/handler :root %)}}]
   ["/lending/graphiql"
    {:get {:handler graphiql/root-handler}}]
   ["/lending/:pool-id"
    {:parameters {:path {:pool-id :uuid}}
     :middleware [pool-id/wrap-pool-id]}
    ["/graphiql" {:middleware [authorize/wrap]
                  :get {:handler graphiql/handler}}]
    ["/graphql" {:middleware [authorize/wrap]
                 :authorize/format :graphql
                 :post {:handler #(graphql/handler :pool %)}}]
    ["/contracts/:contract-id"
     {:parameters {:path {:contract-id :uuid}}}
     ["" {:get {:handler html-contracts/show}}]
     ["/value-list" {:middleware [authorize/wrap-any-manager]
                     :get {:handler html-value-lists/show-for-contract}}]
     ["/picking-list" {:middleware [authorize/wrap-any-manager]
                       :get {:handler html-picking-lists/show-for-contract}}]]
    ["/reservations/value-list"
     {:middleware [authorize/wrap-any-manager]
      :post {:handler html-value-lists/show-for-reservations}}]]])

(defn handler []
  (reitit-ring/ring-handler
   (reitit-ring/router routes
                       {:data {:coercion malli-coercion/coercion
                               :middleware [path-coercion/wrap-not-found
                                            coercion/coerce-request-middleware]}})
   (reitit-ring/create-default-handler
    {:not-found (constantly not-found)
     :method-not-allowed (fn [_] {:status 405
                                  :headers {"Content-Type" "text/plain"}
                                  :body "Method Not Allowed"})})))
