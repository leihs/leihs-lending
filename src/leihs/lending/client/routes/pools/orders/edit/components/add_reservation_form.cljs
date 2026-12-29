(ns leihs.lending.client.routes.pools.orders.edit.components.add-reservation-form
  (:require
   ["@@/customized/button" :refer [Button]]
   ["lucide-react" :refer [List]]
   ["react-i18next" :refer [useTranslation]]
   ["react-router" :as router]
   ["sonner" :refer [toast]]
   [leihs.lending.client.components.date-input :refer [DateInput]]
   [leihs.lending.client.lib.calendar :as cal]
   [leihs.lending.client.lib.date-utils :refer [date-from-iso]]
   [leihs.lending.client.lib.utils :refer [cj jc]]
   [leihs.lending.client.provider.action-error-provider :refer [use-show-error]]
   [leihs.lending.client.routes.pools.orders.edit.components.catalog-dialog :refer [CatalogDialog]]
   [leihs.lending.client.routes.pools.orders.edit.components.model-search-field :refer [ModelSearchField]]
   [leihs.lending.client.routes.pools.orders.edit.components.reservation-lines :refer [group-lines]]
   [leihs.lending.client.routes.pools.orders.edit.data :as data]
   [promesa.core :as p]
   [uix.core :as uix :refer [$ defui]]))

(defn- default-range
  "Date range of the first group in the reservation list, today when there is
   none."
  [lines]
  (let [today (cal/day-key (js/Date.))]
    (if-let [{:keys [start-date end-date]} (first (group-lines lines))]
      [start-date end-date]
      [today today])))

(defn use-dates
  "Dates of the add form, reset to the first group of `lines` whenever its
   range changes. `range` and `set-range!` use \"yyyy-MM-dd\" strings."
  [lines]
  (let [[default-start default-end] (default-range lines)
        [start-date set-start-date!] (uix/use-state #(date-from-iso default-start))
        [end-date set-end-date!] (uix/use-state #(date-from-iso default-end))
        set-range! (uix/use-callback
                    (fn [start end]
                      (set-start-date! (date-from-iso start))
                      (set-end-date! (date-from-iso end)))
                    [])]
    (uix/use-effect
     #(set-range! default-start default-end)
     [set-range! default-start default-end])
    {:start-date start-date
     :end-date end-date
     :range [(cal/day-key start-date) (cal/day-key end-date)]
     :set-start-date! set-start-date!
     :set-end-date! set-end-date!
     :set-range! set-range!}))

(defui AddReservationForm
  "Form adding the model or template picked in the search field to the order,
   over the `dates` from `use-dates`. `on-added` runs after a successful add,
   with the ids of the reservations a template added."
  [{:keys [order dates on-added]}]
  (let [[t] (useTranslation)
        show-error! (use-show-error)
        {:keys [pool-id]} (jc (router/useParams))
        {:keys [start-date end-date set-start-date! set-end-date!]} dates
        date-range {:start-date (cal/day-key start-date)
                    :end-date (cal/day-key end-date)
                    :user-id (get-in order [:user :id])}
        [catalog-open? set-catalog-open!] (uix/use-state false)
        added! (fn [{:keys [name]} reservation-ids]
                 (.. toast (success (t "orders.edit.added" (cj {:name name}))))
                 (on-added reservation-ids))
        add-model! (fn [model]
                     (p/do
                       (data/create-model-reservation! pool-id order (:id model) date-range)
                       (added! model nil)))
        add-template! (fn [template]
                        (p/let [{:keys [createTemplateReservations]}
                                (data/create-template-reservations! pool-id order (:id template) date-range)]
                          (added! template (map :id createTemplateReservations))))
        add! (fn [{:keys [kind] :as item}]
               (p/catch (if (= kind :model) (add-model! item) (add-template! item))
                        show-error!))]

    ($ :div {:class-name "flex flex-wrap items-center gap-2"}
       ($ DateInput {:date start-date
                     :on-change set-start-date!
                     :label (t "orders.edit.start-date")
                     :test-id "new-reservation-start-date"})
       ($ DateInput {:date end-date
                     :on-change set-end-date!
                     :label (t "orders.edit.end-date")
                     :test-id "new-reservation-end-date"})
       ($ ModelSearchField {:date-range date-range :on-select add!})
       ($ Button {:variant "outline"
                  :data-test-id "add-via-catalog"
                  :onClick #(set-catalog-open! true)}
          ($ List)
          (t "orders.edit.add-via-catalog"))
       ($ CatalogDialog {:title (t "orders.edit.add-via-catalog")
                         :date-range date-range
                         :quantity 1
                         :open? catalog-open?
                         :set-open! set-catalog-open!
                         :on-select add-model!}))))
