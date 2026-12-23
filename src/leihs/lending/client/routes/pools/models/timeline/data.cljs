(ns leihs.lending.client.routes.pools.models.timeline.data
  (:require
   [leihs.lending.client.lib.urql :as urql]
   [promesa.core :as p]))

(def timeline-query
  "query ($id: UUID!) {
     today
     model(id: $id) {
       id
       name
       borrowableQuantity
       availabilityChanges {
         date
         groups {
           entitlementGroup {
             id
             name
           }
           inQuantity
           foreignReservationIds
           reservations {
             id
             startDate
             endDate
             quantity
             status
             returnedDate
             item {
               id
               inventoryCode
             }
             user {
               id
               firstname
               lastname
               email
               phone
             }
           }
         }
       }
     }
   }")

(defn loader
  "Loader for /lending/:pool-id/models/:model-id/timeline — the model with its
   availability changes, and today's date."
  [pool-id model-id]
  (let [client (urql/make-pool-client pool-id)]
    (p/let [data (urql/run-query client timeline-query {:id model-id})]
      (if (:model data)
        data
        (throw (js/Response. nil #js {:status 404 :statusText "Model not found"}))))))
