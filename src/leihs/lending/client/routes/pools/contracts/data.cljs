(ns leihs.lending.client.routes.pools.contracts.data
  (:require
   [leihs.lending.client.lib.urql :as urql]
   [leihs.lending.client.lib.verification :as verification]
   [promesa.core :as p]))

(def list-query
  "query ($state: ContractStateEnum, $startDate: Date,
                $endDate: Date, $term: String, $verification: [VerificationEnum!],
                $page: Int, $perPage: Int) {
     contracts(state: $state, startDate: $startDate,
               endDate: $endDate, term: $term, verification: $verification,
               page: $page, perPage: $perPage) {
       items {
         id
         compactId
         state
         createdAt
         quantity
         maxDuration
         user {
           id
           firstname
           lastname
           isSuspended
         }
       }
       totalCount
     }
   }")

(def user-query
  "query ($id: UUID!) {
     user(id: $id) {
       email
       badgeId
       img256Url
       suspendedReason
     }
   }")

(defn use-user-details
  "Loads what the user popover shows on top of what the list already carries."
  [user-id enabled?]
  (-> (urql/use-lazy-query user-query {:id user-id} enabled?)
      (update :data :user)))

(def items-query
  "query ($id: UUID!) {
     contract(id: $id) {
       reservations {
         id
         quantity
         startDate
         endDate
         model { name }
         option { name }
       }
     }
   }")

(defn use-items
  "Loads the reservations the items popover lists."
  [contract-id enabled?]
  (-> (urql/use-lazy-query items-query {:id contract-id} enabled?)
      (update :data #(-> % :contract :reservations))))

(defn list-loader
  "Loader for /lending/:pool-id/contracts — maps the URL search params to
   `contracts` query variables and returns the contracts plus paging state
   and the effective verification levels (`default-levels` when the URL has
   none)."
  [pool-id search-params default-levels]
  (let [get-param (fn [k] (not-empty (.get search-params k)))
        levels (verification/selected-levels search-params default-levels)
        page (js/parseInt (or (get-param "page") "1"))
        per-page (js/parseInt (or (get-param "size") "50"))
        variables (cond-> {:page page :perPage per-page}
                    (get-param "state") (assoc :state (get-param "state"))
                    (get-param "startDate") (assoc :startDate (get-param "startDate"))
                    (get-param "endDate") (assoc :endDate (get-param "endDate"))
                    (get-param "term") (assoc :term (get-param "term"))
                    (seq levels) (assoc :verification (clj->js levels)))
        client (urql/make-pool-client pool-id)]
    (p/let [data (urql/run-query client list-query variables)]
      {:contracts (get-in data [:contracts :items])
       :page page
       :per-page per-page
       :verification levels
       :total-count (get-in data [:contracts :totalCount])})))
