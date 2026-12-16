(ns leihs.lending.server.html.picking-lists
  (:require
   [clojure.string :as str]
   [leihs.core.settings :refer [settings]]
   [leihs.core.time-zone :as time-zone]
   [leihs.lending.server.html.print-helpers :as print]
   [leihs.lending.server.i18n :refer [format-date t]]
   [leihs.lending.server.resources.contracts :as contracts]
   [leihs.lending.server.resources.inventory-pools :as inventory-pools]
   [leihs.lending.server.resources.reservations :as reservations]
   [leihs.lending.server.resources.users :as users]))

(defn- location [{:keys [item_room_name item_shelf]}]
  (->> [item_room_name item_shelf]
       (remove str/blank?)
       (str/join " / ")))

(defn- lines-table [end-date lines pool locale]
  (let [pickup? (:enable_alternative_pickup_locations pool)]
    [:section.list
     [:table
      [:thead
       [:tr
        [:th.end_date {:colspan (if pickup? 5 4)
                       :style "text-align: left; padding: 2em 0em 1em 0em;"}
         (str (t :contract.end-date locale) ": " (format-date end-date locale))]]
       [:tr
        [:td.quantity (t :contract.quantity locale)]
        [:td.inventory_code (t :contract.inventory-code locale)]
        [:td.model_name (t :contract.model locale)]
        [:td.location (str (t :picking-list.room locale) " / " (t :picking-list.shelf locale))]
        (when pickup? [:td.pickup_location (t :picking-list.pickup-location locale)])]]
      [:tbody
       (for [line (sort-by (juxt (comp some? :option_id) location :model_name) lines)]
         [:tr {:style "vertical-align: top"}
          [:td.quantity (:quantity line)]
          [:td.inventory_code (:item_inventory_code line)]
          [:td.model_name (:model_name line)]
          [:td.location (if (:option_id line)
                          [:i (t :picking-list.location-not-defined locale)]
                          (location line))]
          (when pickup?
            [:td.pickup_location (or (:pickup_location_name line)
                                     (:default_pickup_location_name pool))])])]]]))

(defn show-for-contract
  "One table per end date, sorted by location, options last."
  [{:keys [tx pool-id authenticated-entity parameters]}]
  (let [contract-id (get-in parameters [:path :contract-id])]
    (if-let [contract (contracts/get-by-id tx pool-id contract-id)]
      (let [locale (print/viewer-locale tx authenticated-entity)
            delegated-user-id (users/delegated-user-id tx {:contract-id contract-id})
            pool (inventory-pools/get-by-id tx pool-id)
            title (t :picking-list.title locale)]
        (print/html-response
         {:title title
          :locale locale
          :stylesheets ["contract.css" "lists.css"]}
         [:div.picking_list
          [:h1 title]
          [:div.date (format-date (time-zone/today tx) locale)]
          (print/parties-section
           {:user (users/get-by-id tx (:user_id contract))
            :delegated-user (some->> delegated-user-id (users/get-by-id tx))
            :pool pool
            :app-settings (settings tx [:contract_lending_party_string])
            :locale locale})
          (for [[end-date lines] (->> (reservations/get-with-details-for-contract
                                       tx contract-id pool-id)
                                      (group-by :end_date)
                                      (sort-by key))]
            (lines-table end-date lines pool locale))]))
      print/not-found-response)))
