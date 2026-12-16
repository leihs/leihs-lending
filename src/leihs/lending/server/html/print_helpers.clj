(ns leihs.lending.server.html.print-helpers
  "Shared parts of the printable documents."
  (:require
   [clojure.string :as str]
   [hiccup2.core :as hiccup]
   [leihs.core.languages :as lang]
   [leihs.core.time-zone :as time-zone]
   [leihs.lending.server.i18n :refer [format-number t]]
   [leihs.lending.server.resources.accessories :as accessories]
   [leihs.lending.server.resources.items :as items])
  (:import
   [java.time ZoneOffset]
   [java.time.temporal WeekFields]))

(defn week-of-year
  "ISO 8601 week number, zero-padded like legacy."
  [date]
  (format "%02d" (.get date (.weekOfWeekBasedYear WeekFields/ISO))))

(defn nl->br
  "Legacy renders this text through Rails' simple_format, which turns
  newlines into <br> -- plain text would just collapse them."
  [text]
  (->> (str/split (or text "") #"\n")
       (interpose [:br])))

(defn full-name [user]
  (when user (str (:firstname user) " " (:lastname user))))

(defn returned-by
  "Legacy's User#short_name: full name for delegations, else initial and
  last name, falling back to login and email."
  [{:keys [returned_to_user_firstname returned_to_user_lastname returned_to_user_login
           returned_to_user_email returned_to_user_delegator_user_id]}]
  (let [full (str/trim (str returned_to_user_firstname " " returned_to_user_lastname))
        short (str/trim (str (when-not (str/blank? returned_to_user_firstname)
                               (str (first returned_to_user_firstname) "."))
                             " " returned_to_user_lastname))]
    (if returned_to_user_delegator_user_id
      (not-empty full)
      (or (not-empty short)
          (not-empty (str/trim (str returned_to_user_login)))
          returned_to_user_email))))

(defn created-on
  "Date the contract was created, in the settings time zone -- created_at
  holds UTC wall-clock time."
  [contract time-zone-name]
  (-> (:created_at contract)
      (.atZone ZoneOffset/UTC)
      (.withZoneSameInstant (time-zone/zone-id time-zone-name))
      .toLocalDate))

(defn format-money [amount app-settings locale]
  (str (format-number (or amount 0) locale) " " (:local_currency_string app-settings)))

(defn sum-price [lines]
  (->> lines (keep :price) (reduce + 0)))

(defn model-details
  "Accessories by model id and package contents by item id, as needed by
  `line-model-cell`."
  [tx pool-id lines]
  (let [model-ids (->> lines (keep :model_id) distinct)
        package-item-ids (->> lines
                              (filter :model_is_package)
                              (keep :item_id)
                              distinct)]
    {:accessories-by-model (when (seq model-ids)
                             (accessories/active-by-model-id tx model-ids pool-id))
     :children-by-item (when (seq package-item-ids)
                         (items/children-by-parent-id tx package-item-ids))}))

(defn line-model-cell [line {:keys [accessories-by-model children-by-item]}]
  [:td.model_name
   (:model_name line)
   (when (= "Software" (:model_type line))
     (list [:br] (:item_serial_number line)))
   (when (:model_is_package line)
     [:ul (for [child (get children-by-item (:item_id line))]
            [:li (:model_name child) " " (:inventory_code child)])])
   (when-let [names (seq (map :name (get accessories-by-model (:model_id line))))]
     [:ul (for [name names] [:li name])])])

(defn- customer-section [user delegated-user locale]
  (let [contact (or delegated-user user)]
    [:div.customer
     [:label (t :contract.borrower locale)]
     [:span.name (full-name user)]
     (when delegated-user (list [:br] [:span.name (full-name delegated-user)]))
     (when (:address contact) [:span.street (:address contact)])
     [:span.zip_city (str (:zip contact) " " (:city contact))]]))

(defn- inventory-pool-section [pool app-settings locale]
  [:div.inventory_pool
   [:label (t :contract.lender locale)]
   [:span.name (:name pool)]
   [:span (nl->br (:contract_lending_party_string app-settings))]])

(defn parties-section [{:keys [user delegated-user pool app-settings locale]}]
  [:section.parties
   (customer-section user delegated-user locale)
   (inventory-pool-section pool app-settings locale)
   [:div.clear]])

(defn viewer-locale [tx authenticated-entity]
  (:locale (lang/get-the-one-to-use tx (:id authenticated-entity))))

(defn html-response
  "Full HTML page. `stylesheets` are file names in /lending/print/."
  [{:keys [title locale stylesheets]} content]
  {:status 200
   :headers {"Content-Type" "text/html; charset=utf-8"
             "Cache-Control" "no-store"}
   :body (str
          "<!DOCTYPE html>"
          (hiccup/html
           [:html {:lang locale}
            [:head
             [:meta {:charset "utf-8"}]
             [:title (str title " | leihs")]
             (for [file stylesheets]
               [:link {:rel "stylesheet" :href (str "/lending/print/" file)}])]
            [:body content]]))})

(def not-found-response
  {:status 404 :headers {"Content-Type" "text/plain"} :body "Not Found"})

(def forbidden-response
  {:status 403 :headers {"Content-Type" "text/plain"} :body "Forbidden"})
