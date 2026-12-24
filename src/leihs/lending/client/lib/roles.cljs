(ns leihs.lending.client.lib.roles
  (:require
   ["react-router" :refer [useParams useRouteLoaderData]]))

(defn group-manager?
  "Whether `role` is group manager, i.e. below lending manager."
  [role]
  (= "GROUP_MANAGER" role))

(defn use-group-manager?
  "Whether the caller is a pure group manager in the pool of the URL."
  []
  (let [pool-id (aget (useParams) "pool-id")]
    (->> (useRouteLoaderData "root") :currentUser :availablePools
         (some #(when (= pool-id (:id %)) (:role %)))
         group-manager?)))
