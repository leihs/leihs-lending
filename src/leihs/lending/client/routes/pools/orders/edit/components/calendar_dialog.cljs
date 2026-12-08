(ns leihs.lending.client.routes.pools.orders.edit.components.calendar-dialog
  (:require
   ["@@/customized/button" :refer [Button]]
   ["@@/dialog" :refer [Dialog DialogClose DialogContent DialogDescription
                        DialogFooter DialogHeader DialogTitle]]
   ["@@/input" :refer [Input]]
   ["@@/select" :refer [Select SelectContent SelectItem SelectTrigger
                        SelectValue]]
   ["@@/spinner" :refer [Spinner]]
   ["date-fns" :as date-fns]
   ["react-i18next" :refer [useTranslation]]
   ["react-router" :as router]
   [leihs.lending.client.components.date-input :refer [DateInput]]
   [leihs.lending.client.components.booking-calendar.grid :refer [BookingCalendar]]
   [leihs.lending.client.components.booking-calendar.month-nav :refer [MonthNav]]
   [leihs.lending.client.lib.calendar :as cal]
   [leihs.lending.client.lib.date-utils :refer [date-from-iso]]
   [leihs.lending.client.lib.utils :refer [jc]]
   [leihs.lending.client.provider.action-error-provider :refer [use-show-error]]
   [leihs.lending.client.routes.pools.orders.edit.components.availability-info
    :refer [AvailabilityInfo]]
   [leihs.lending.client.routes.pools.orders.edit.data :as data]
   [promesa.core :as p]
   [uix.core :as uix :refer [$ defui]]))

(defn- merge-lines
  "The lines merged by model, summing their quantities and reservations, in
   the order of their first occurrence."
  [lines]
  (let [groups (group-by #(get-in % [:model :id]) lines)]
    (->> (distinct (map #(get-in % [:model :id]) lines))
         (mapv (fn [model-id]
                 (let [model-lines (get groups model-id)]
                   (assoc (first model-lines)
                          :quantity (apply + (map :quantity model-lines))
                          :reservationIds (vec (mapcat :reservationIds model-lines)))))))))

(defui LineSummary
  "One of the edited lines, with the quantity it asks for and its availability
   over the chosen date range (nil while loading)."
  [{:keys [line quantity availability error?]}]
  ($ :div {:class-name "flex items-center gap-3 border-b px-3 py-2 last:border-b-0"
           :data-test-id "calendar-line"}
     ($ :span {:class-name "w-8 shrink-0 tabular-nums"} (str quantity "×"))
     ($ :span {:class-name "font-semibold"} (get-in line [:model :name]))
     ($ :div {:class-name "ml-auto shrink-0"}
        ($ AvailabilityInfo {:model (:model line)
                             :quantity quantity
                             :available-quantity (:availableQuantity availability)
                             :total-available-quantity (:totalAvailableQuantity availability)
                             :error? error?}))))

(defui CalendarDialog
  "Changes the date range — and, for a single model, the quantity — of the
   order's selected reservation lines. The calendar shows the availability the
   change would meet, with the edited reservations taken out of it. A single
   line is shown with quantities per day, several with a verdict per day.
   `on-saved` is called once the change is saved."
  [{:keys [order lines open? set-open! on-saved]}]
  (let [[t] (useTranslation)
        show-error! (use-show-error)
        {:keys [pool-id]} (jc (router/useParams))
        user (:user order)
        merged-lines (merge-lines lines)
        single-line (when (= 1 (count merged-lines)) (first merged-lines))
        initial-quantity (or (:quantity single-line) 1)
        model-id (get-in single-line [:model :id])
        single-line? (some? model-id)
        reservation-ids (vec (mapcat :reservationIds lines))
        start-iso (first (sort (map :startDate lines)))
        end-iso (last (sort (map :endDate lines)))

        [start-date set-start-date!] (uix/use-state nil)
        [end-date set-end-date!] (uix/use-state nil)
        [month set-month!] (uix/use-state #(date-fns/startOfMonth (js/Date.)))
        [quantity set-quantity!] (uix/use-state 1)
        [quantity-input set-quantity-input!] (uix/use-state "1")
        [saving? set-saving!] (uix/use-state false)

        today (date-fns/startOfDay (js/Date.))
        {grid-start :start grid-end :end} (cal/grid-range month)
        range-variables {:startDate (cal/day-key grid-start)
                         :endDate (cal/day-key grid-end)}

        model-result (data/use-model-availability
                      (merge range-variables
                             {:modelId model-id
                              :userId (:id user)
                              :excludeReservationIds reservation-ids})
                      (and open? single-line?))
        reservations-result (data/use-reservations-availability
                             (merge range-variables {:reservationIds reservation-ids})
                             (and open? (not single-line?)))
        {days :data ready? :ready? error? :error?} (if single-line?
                                                     model-result
                                                     reservations-result)
        {lines-availability :data lines-error? :error?}
        (data/use-lines-availability
         (mapv #(get-in % [:model :id]) merged-lines)
         {:start-date (some-> start-date cal/day-key)
          :end-date (some-> end-date cal/day-key)
          :user-id (:id user)
          :exclude-reservation-ids reservation-ids}
         (and open? (some? start-date) (some? end-date)))

        available? (if single-line?
                     (fn [day] (>= (or (:availableQuantity day) 0) quantity))
                     :available)

        change-range! (fn [from to]
                        (set-start-date! from)
                        (set-end-date! to))
        show-month! #(set-month! (date-fns/startOfMonth %))
        change-start! (fn [date]
                        (change-range! date (cal/later date end-date))
                        (show-month! date))
        change-end! (fn [date]
                      (change-range! (cal/earlier start-date date) date)
                      (show-month! date))
        save! (fn []
                (set-saving! true)
                (-> (data/update-lines! pool-id order merged-lines
                                        {:start-date (cal/day-key start-date)
                                         :end-date (cal/day-key end-date)
                                         :quantity (when single-line? quantity)})
                    (p/then (fn [_]
                              (set-open! false)
                              (on-saved)))
                    (p/catch show-error!)
                    (p/finally (fn [_ _] (set-saving! false)))))]

    (uix/use-effect
     (fn []
       (when open?
         (let [from (date-from-iso start-iso)]
           (set-start-date! from)
           (set-end-date! (date-from-iso end-iso))
           (set-quantity! initial-quantity)
           (set-quantity-input! (str initial-quantity))
           (set-month! (date-fns/startOfMonth (or from (js/Date.)))))))
     [open? start-iso end-iso initial-quantity])

    ($ Dialog {:open open? :on-open-change set-open!}
       ($ DialogContent {:class-name "flex max-h-[calc(100dvh-2rem)] flex-col sm:max-w-[980px]"
                         :data-test-id "calendar-dialog"}

          ($ DialogHeader
             ($ DialogTitle (t "orders.calendar.title"))
             ($ DialogDescription (str (:firstname user) " " (:lastname user))))

          ($ :div {:class-name "-mx-6 grid min-h-0 flex-1 gap-4 overflow-y-auto px-6"}
             ;; bottom aligned so the labelled quantity field lines up with the rest
             ($ :div {:class-name "flex items-end gap-2"}
                ($ MonthNav {:month month :set-month! set-month! :min-date today})
                ($ :div {:class-name "ml-auto flex items-end gap-2"}
                   ($ DateInput {:date start-date
                                 :on-change change-start!
                                 :min-date today
                                 :label (t "orders.edit.start-date")
                                 :test-id "calendar-start-date"})
                   ($ :span {:class-name "mb-2 text-muted-foreground"} "–")
                   ($ DateInput {:date end-date
                                 :on-change change-end!
                                 :min-date today
                                 :label (t "orders.edit.end-date")
                                 :test-id "calendar-end-date"})
                   (when single-line?
                     ($ :div {:class-name "grid gap-1"}
                        ($ :label {:class-name "text-xs text-muted-foreground"
                                   :html-for "calendar-quantity"}
                           (t "orders.calendar.quantity"))
                        ($ Input {:id "calendar-quantity"
                                  :type "number"
                                  :min 1
                                  :class-name "w-18"
                                  :data-test-id "calendar-quantity"
                                  :value quantity-input
                                  :on-change #(let [value (.. % -target -value)
                                                    n (js/parseInt value)]
                                                (set-quantity-input! value)
                                                (when (>= n 1) (set-quantity! n)))
                                  :on-blur #(set-quantity-input! (str quantity))})))
                   ;; TODO entitlement groups once the backend exposes them
                   ($ Select {:value "user" :disabled true}
                      ($ SelectTrigger {:class-name "w-44"
                                        :aria-label (t "orders.calendar.borrower")}
                         ($ SelectValue))
                      ($ SelectContent
                         ($ SelectItem {:value "user"} (t "orders.calendar.borrower"))))))

             ($ :div {:class-name "relative"}
                (when-not ready?
                  ($ :div {:class-name "absolute inset-0 z-10 flex items-center justify-center bg-background/60"
                           :aria-busy true}
                     ($ Spinner)))
                (if error?
                  ($ :div {:class-name "p-4 text-center text-sm text-error"}
                     (t "common.load-error"))
                  ($ BookingCalendar {:month month
                                      :set-month! set-month!
                                      :days (cal/index-by-date days)
                                      :start-date start-date
                                      :end-date end-date
                                      :on-range-change change-range!
                                      :single-line? single-line?
                                      :available? available?
                                      :min-date today})))

             ($ :div {:class-name "rounded-md border text-sm"}
                (for [line merged-lines
                      :let [model-id (get-in line [:model :id])]]
                  ($ LineSummary {:key model-id
                                  :line line
                                  :quantity (if single-line? quantity (:quantity line))
                                  :availability (get lines-availability model-id)
                                  :error? lines-error?}))))

          ($ DialogFooter
             ($ DialogClose {:as-child true}
                ($ Button {:type "button" :variant "outline"} (t "common.cancel")))
             ($ Button {:type "button"
                        :data-test-id "calendar-save"
                        :disabled (or saving? (nil? start-date) (nil? end-date))
                        :onClick save!}
                (when saving? ($ Spinner))
                (t "orders.calendar.save")))))))
