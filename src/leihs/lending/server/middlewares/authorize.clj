(ns leihs.lending.server.middlewares.authorize
  (:require
   [leihs.core.graphql.helpers :refer [error-as-graphql-object]]
   [leihs.core.user.permissions :as permissions]))

(def LENDING-MANAGER-ROLES #{"lending_manager" "inventory_manager"})

(defn pool-role
  "The caller's highest role in the pool, nil if none."
  [pool-id {:keys [access-rights]}]
  (some #(when (= (:inventory_pool_id %) pool-id) (:role %))
        access-rights))

(defn lending-manager?
  "Whether the caller is lending manager or above in the pool."
  [pool-id authenticated-entity]
  (contains? LENDING-MANAGER-ROLES (pool-role pool-id authenticated-entity)))

(defn wrap-resolver-lending-manager
  "Wraps a resolver to throw 403 unless the caller is lending manager or above."
  [resolver]
  (fn [{{:keys [pool-id authenticated-entity]} :request :as context} args value]
    (when-not (lending-manager? pool-id authenticated-entity)
      (throw (ex-info "Not authorized" {:status 403})))
    (resolver context args value)))

(defn- deny [request]
  (let [fmt (get-in request [:reitit.core/match :data :authorize/format])]
    (if (= fmt :graphql)
      {:status 403 :body (error-as-graphql-object "FORBIDDEN" "Not authorized")}
      {:status 403 :headers {"Content-Type" "text/plain"} :body "Forbidden"})))

(defn wrap
  "Admits group managers and above in the request's pool."
  [handler]
  (fn [{:keys [pool-id authenticated-entity] :as request}]
    (if (permissions/manager-in-pool? pool-id authenticated-entity)
      (handler request)
      (deny request))))
