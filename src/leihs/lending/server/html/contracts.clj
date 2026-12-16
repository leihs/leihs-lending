(ns leihs.lending.server.html.contracts
  (:require
   [clojure.string :as str]
   [leihs.core.settings :refer [settings]]
   [leihs.core.time-zone :as time-zone]
   [leihs.core.user.permissions :as permissions]
   [leihs.lending.server.html.print-helpers :as print]
   [leihs.lending.server.i18n :refer [format-date t]]
   [leihs.lending.server.resources.contracts :as contracts-resource]
   [leihs.lending.server.resources.inventory-pools :as inventory-pools]
   [leihs.lending.server.resources.orders :as orders]
   [leihs.lending.server.resources.reservations :as reservations]
   [leihs.lending.server.resources.users :as users])
  (:import
   [com.google.zxing BarcodeFormat EncodeHintType]
   [com.google.zxing.client.j2se MatrixToImageWriter]
   [com.google.zxing.oned Code128Writer]
   [java.io ByteArrayOutputStream]
   [java.util Base64]))

(defn- authorized? [tx pool-id authenticated-entity contract]
  (let [user-id (:id authenticated-entity)]
    (or (= user-id (:user_id contract))
        (users/delegated-user-of? tx user-id (:user_id contract))
        (permissions/manager-in-pool? pool-id authenticated-entity))))

(defn- barcode-data-uri
  "Code128 barcode PNG, base64-embedded -- mirrors legacy's
  barcode_for_contract (Barby::Code128B, height: 25, ~1px/module), including
  the ' C ' prefix in case downstream scanning tooling depends on it to
  identify contract barcodes. Width 0 makes zxing auto-size to the minimal
  width the content needs at 1px/module. Margin 0 drops the quiet zone so
  the bars align with the text; contract.css adds back Barby's 10px top margin."
  [compact-id]
  (let [content (str " C " compact-id)
        matrix (.encode (Code128Writer.) content BarcodeFormat/CODE_128 0 25
                        {EncodeHintType/MARGIN (int 0)})
        baos (ByteArrayOutputStream.)]
    (MatrixToImageWriter/writeToStream matrix "PNG" baos)
    (str "data:image/png;base64," (.encodeToString (Base64/getEncoder) (.toByteArray baos)))))

(defn- contract-data [tx pool-id contract locale]
  (let [contract-id (:id contract)
        user (users/get-by-id tx (:user_id contract))
        delegated-user-id (users/delegated-user-id tx {:contract-id contract-id})
        delegated-user (when delegated-user-id
                         (users/get-by-id tx delegated-user-id))
        handed-over-by-user-id (reservations/contract-handed-over-by-user-id tx contract-id)
        handed-over-by-user (when handed-over-by-user-id
                              (users/get-by-id tx handed-over-by-user-id))
        pool (inventory-pools/get-by-id tx pool-id)
        lines (reservations/get-with-details-for-contract tx contract-id pool-id)
        contact-details (orders/contact-details-for-contract tx contract-id)
        app-settings (settings tx [:local_currency_string
                                   :contract_lending_party_string
                                   :include_customer_email_in_contracts
                                   :time_zone])]
    {:contract contract
     :created-on (print/created-on contract (:time_zone app-settings))
     :user user
     :delegated-user delegated-user
     :handed-over-by-user handed-over-by-user
     :pool pool
     :returned-lines (filter :returned_date lines)
     :not-returned-lines (remove :returned_date lines)
     :model-details (print/model-details tx pool-id lines)
     :contact-details contact-details
     :app-settings app-settings
     :total-price (print/sum-price lines)
     :today (time-zone/today tx)
     :locale locale}))

(defn- lines-table [title lines model-details locale]
  (when (seq lines)
    [:section.list
     [:h2 title]
     [:table
      [:thead
       [:tr
        [:td.quantity (t :contract.quantity locale)]
        [:td.inventory_code (t :contract.inventory-code locale)]
        [:td.model_name (t :contract.model locale)]
        [:td.end_date (t :contract.end-date locale)]
        [:td.returning_date (t :contract.return locale)]]]
      [:tbody
       (for [line lines]
         [:tr {:style "vertical-align: top"}
          [:td.quantity (:quantity line)]
          [:td.inventory_code (:item_inventory_code line)]
          (print/line-model-cell line model-details)
          [:td.end_date (format-date (:end_date line) locale)]
          [:td.returning_date
           (when (:returned_date line)
             (list (format-date (:returned_date line) locale) " " (print/returned-by line)))]])]]]))

(defn- contact-section [user delegated-user contact-details app-settings locale]
  (let [contact (or delegated-user user)
        emails (->> [(:email contact) (:secondary_email contact)]
                    (remove str/blank?))]
    (when (or (seq contact-details) (:include_customer_email_in_contracts app-settings))
      [:section.customer-contact {:style "margin-bottom: 0.5cm; margin-top: -0.5cm;"}
       [:label {:style "font-weight: bold"} (t :contract.contact-details locale)]
       (when (and (:include_customer_email_in_contracts app-settings) (seq emails))
         [:div.customer-email
          [:span.email {:style "display: block"} (str "E-Mail: " (str/join " / " emails))]])
       (when (seq contact-details)
         [:div.contact-details
          [:span.email {:style "display: block"} (str/join " / " contact-details)]])
       [:div.clear]])))

(defn- page [{:keys [contract created-on user delegated-user handed-over-by-user
                     returned-lines not-returned-lines model-details
                     contact-details app-settings total-price today locale]
              :as data}]
  (print/html-response
   {:title (t :contract.page-title locale {:id (:compact_id contract)})
    :locale locale
    :stylesheets ["contract.css"]}
   [:div.contract
    [:div.barcode
     [:img {:src (barcode-data-uri (:compact_id contract))}]]
    [:h1
     (t :contract.title locale {:id (:compact_id contract)
                                :date (format-date created-on locale)})
     [:span.weeknumber " W" (print/week-of-year created-on)]]
    [:div.date (format-date today locale)]

    (print/parties-section data)

    (contact-section user delegated-user contact-details app-settings locale)

    (lines-table (t :contract.returned-items locale) returned-lines model-details locale)
    (lines-table (t :contract.borrowed-items locale) not-returned-lines model-details locale)

    [:section.total-value
     [:p [:strong (t :contract.total-price locale)]]
     [:p (print/format-money total-price app-settings locale)]]

    [:section.dontbreak
     [:section.purposes
      [:h2 (t :contract.purpose locale)]
      [:p (print/nl->br (:purpose contract))]]
     [:section.note
      (when (:note contract)
        (list [:h2 (t :contract.additional-notes locale)]
              [:p (print/nl->br (:note contract))]))]
     [:section.terms_and_signature
      [:p.terms (t :contract.terms locale)]
      [:hr]
      [:span (t :contract.signature locale)]]

     (when handed-over-by-user
       [:section [:p (t :contract.served-by locale
                        {:name (print/full-name handed-over-by-user)})]])]]))

(defn show [{:keys [tx pool-id authenticated-entity parameters]}]
  (let [contract-id (get-in parameters [:path :contract-id])
        contract (contracts-resource/get-by-id tx pool-id contract-id)]
    (cond
      (nil? contract) print/not-found-response
      (not (authorized? tx pool-id authenticated-entity contract)) print/forbidden-response
      :else (page (contract-data tx pool-id contract
                                 (print/viewer-locale tx authenticated-entity))))))
