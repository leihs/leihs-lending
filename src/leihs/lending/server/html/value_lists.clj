(ns leihs.lending.server.html.value-lists
  (:require
   [leihs.core.settings :refer [settings]]
   [leihs.core.time-zone :as time-zone]
   [leihs.lending.server.html.print-helpers :as print]
   [leihs.lending.server.i18n :refer [format-date t]]
   [leihs.lending.server.resources.contracts :as contracts]
   [leihs.lending.server.resources.inventory-pools :as inventory-pools]
   [leihs.lending.server.resources.reservations :as reservations]
   [leihs.lending.server.resources.users :as users]))

(defn- merge-unassigned
  "Merges the lines without inventory code per model and end date."
  [lines]
  (let [merge-key #(if (:item_inventory_code %)
                     (:id %)
                     [(:model_id %) (:end_date %)])
        groups (group-by merge-key lines)]
    (for [k (distinct (map merge-key lines))
          :let [group (get groups k)]]
      (assoc (first group)
             :quantity (reduce + (map :quantity group))
             :price (print/sum-price group)))))

(defn- add-numbers
  "Adds the consecutive number, a range like 2/4 when the quantity exceeds 1."
  [lines]
  (map (fn [{:keys [quantity] :as line} end]
         (assoc line :number (if (> quantity 1)
                               (str (inc (- end quantity)) "/" end)
                               end)))
       lines
       (rest (reductions + 0 (map :quantity lines)))))

(defn- lines-table
  [lines {:keys [title return? model-details app-settings locale]}]
  (when (seq lines)
    [:section.list
     (when title [:h2 title])
     [:table
      [:thead
       [:tr
        [:td.consecutive_number (t :value-list.number locale)]
        [:td.inventory_code (t :contract.inventory-code locale)]
        [:td.model_name (t :contract.model locale)]
        [:td.end_date (t :contract.end-date locale)]
        (when return? [:td.returning_date (t :contract.return locale)])
        [:td.quantity (t :contract.quantity locale)]
        [:td.item_price (t :value-list.value locale)]]]
      [:tbody
       (for [line lines]
         [:tr
          [:td.consecutive_number (:number line)]
          [:td.inventory_code (:item_inventory_code line)]
          (if model-details
            (print/line-model-cell line model-details)
            [:td.model_name (:model_name line)])
          [:td.end_date (format-date (:end_date line) locale)]
          (when return?
            [:td.returning_date
             (format-date (:returned_date line) locale) " " (print/returned-by line)])
          [:td.quantity (:quantity line)]
          [:td.item_price (print/format-money (:price line) app-settings locale)]])]
      [:tfoot.total
       [:tr
        [:td {:colspan (if return? 5 4)} [:strong (t :value-list.total locale)]]
        [:td.quantity [:strong (reduce + (map :quantity lines))]]
        [:td.value
         [:strong (print/format-money (print/sum-price lines) app-settings locale)]]]]]]))

(defn- page [{:keys [page-title heading today locale] :as data} & tables]
  (print/html-response
   {:title page-title
    :locale locale
    :stylesheets ["contract.css" "lists.css"]}
   [:div.value_list
    [:h1 heading]
    [:div.date (format-date today locale)]
    (print/parties-section data)
    tables]))

(defn- common-data [tx pool-id authenticated-entity user-id delegated-user-id]
  {:user (users/get-by-id tx user-id)
   :delegated-user (some->> delegated-user-id (users/get-by-id tx))
   :pool (inventory-pools/get-by-id tx pool-id)
   :app-settings (settings tx [:local_currency_string
                               :contract_lending_party_string
                               :time_zone])
   :today (time-zone/today tx)
   :locale (print/viewer-locale tx authenticated-entity)})

(defn show-for-contract
  "Open and returned items in separate tables, each with its total."
  [{:keys [tx pool-id authenticated-entity parameters]}]
  (let [contract-id (get-in parameters [:path :contract-id])]
    (if-let [contract (contracts/get-by-id tx pool-id contract-id)]
      (let [{:keys [app-settings locale] :as data}
            (common-data tx pool-id authenticated-entity (:user_id contract)
                         (users/delegated-user-id tx {:contract-id contract-id}))
            lines (reservations/get-with-details-for-contract tx contract-id pool-id)
            created-on (print/created-on contract (:time_zone app-settings))
            [open returned] (->> (concat (remove :returned_date lines)
                                         (filter :returned_date lines))
                                 add-numbers
                                 (split-with (complement :returned_date)))
            table-opts {:model-details (print/model-details tx pool-id lines)
                        :app-settings app-settings
                        :locale locale}]
        (page (assoc data
                     :page-title (t :value-list.page-title-for-contract locale
                                    {:id (:compact_id contract)})
                     :heading (list (t :value-list.title-for-contract locale
                                       {:id (:compact_id contract)
                                        :date (format-date created-on locale)})
                                    [:span.weeknumber " W" (print/week-of-year created-on)]))
              (lines-table open (assoc table-opts
                                       :title (t :contract.borrowed-items locale)))
              (lines-table returned (assoc table-opts
                                           :title (t :contract.returned-items locale)
                                           :return? true))))
      print/not-found-response)))

(defn show-for-reservations
  "The reservations given by the form param `ids`."
  [{:keys [tx pool-id authenticated-entity form-params-raw]}]
  (let [ids (->> form-params-raw :ids list flatten (remove nil?) (map parse-uuid))]
    (if (some nil? ids)
      print/not-found-response
      (let [{:keys [user_id delegated_user_id]} (first (reservations/get-in-pool tx pool-id ids))
            {:keys [app-settings locale] :as data}
            (common-data tx pool-id authenticated-entity user_id delegated_user_id)
            title (t :value-list.title locale)]
        (page (assoc data :page-title title :heading title)
              (-> (reservations/get-with-details tx ids pool-id)
                  merge-unassigned
                  add-numbers
                  (lines-table {:app-settings app-settings :locale locale})))))))
