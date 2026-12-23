(ns leihs.lending.client.routes.pools.models.timeline.page
  (:require
   ["@@/card" :refer [Card CardContent CardHeader CardTitle]]
   ["@@/customized/button" :refer [Button]]
   ["@@/popover" :refer [Popover PopoverAnchor PopoverContent]]
   ["@@/select" :refer [Select SelectContent SelectItem SelectTrigger
                        SelectValue]]
   ["cn" :refer [cn]]
   ["date-fns" :as date-fns]
   ["lucide-react" :refer [CalendarCheck CalendarRange Info Mail Phone]]
   ["react-i18next" :refer [useTranslation]]
   ["react-router" :as router]
   [leihs.lending.client.lib.calendar :as cal]
   [leihs.lending.client.lib.date-utils :refer [date-from-iso format-date]]
   [leihs.lending.client.lib.utils :refer [cj]]
   [uix.core :as uix :refer [$ defui]]))

(def ^:private day-width
  "Width of a day column in px, matching `w-10`."
  40)

(def ^:private days-before-today
  "How far back the timeline goes."
  7)

(def ^:private months-after-today
  "How far ahead the timeline goes."
  3)

(defn- group-key [group]
  (or (get-in group [:entitlementGroup :id]) "general"))

(defn- change-at
  "The change holding on the day (\"yyyy-MM-dd\"), nil before the first one."
  [changes day]
  (last (take-while #(<= (compare (:date %) day) 0) changes)))

(defn- groups-of
  "Distinct groups over all changes, in the order they come, the general group
   last."
  [changes]
  (->> changes
       (mapcat :groups)
       (reduce (fn [acc group]
                 (if (some #(= (group-key %) (group-key group)) acc)
                   acc
                   (conj acc group)))
               [])
       (sort-by #(= "general" (group-key %)))))

(defn- release-dates
  "Reservation id -> date of the first change after the last one holding it,
   i.e. from when it no longer counts. Absent when it counts to the end."
  [changes]
  (let [ids-of (fn [change]
                 (set (for [group (:groups change)
                            reservation (:reservations group)]
                        (:id reservation))))]
    (reduce (fn [acc [change next-change]]
              (let [next-ids (ids-of next-change)]
                (reduce #(cond-> %1 (not (next-ids %2)) (assoc %2 (:date next-change)))
                        acc
                        (ids-of change))))
            {}
            (partition 2 1 changes))))

(defn- quota
  "The group's entitled quantity (general group: borrowable items minus all
   entitlements): its quantity left plus the reservations allocated to it."
  [group]
  (apply + (:inQuantity group) (map :quantity (:reservations group))))

(defn- bar-order
  "Sort key: start and end date, the user's first and last name, ids for
   namesakes."
  [{:keys [startDate endDate user id]}]
  [startDate endDate (:firstname user) (:lastname user) (:id user) id])

(defn- reservations-by-group
  "Group key -> its reservations over all changes, each reservation under the
   first group holding it, sorted by `bar-order`. Each gets its `:releaseDate`
   (see `release-dates`) and `:foreign` when its user is not a member of the
   group."
  [changes]
  (let [releases (release-dates changes)
        entries (for [change changes
                      group (:groups change)
                      :let [foreign-ids (set (:foreignReservationIds group))]
                      reservation (:reservations group)]
                  [(group-key group)
                   (assoc reservation
                          :releaseDate (get releases (:id reservation))
                          :foreign (contains? foreign-ids (:id reservation)))])]
    (->> entries
         (reduce (fn [{:keys [seen] :as acc} [k reservation]]
                   (if (seen (:id reservation))
                     acc
                     (-> acc
                         (update :seen conj (:id reservation))
                         (update-in [:by-group k] (fnil conj []) reservation))))
                 {:seen #{} :by-group {}})
         :by-group
         (reduce-kv (fn [acc k reservations]
                      (assoc acc k (sort-by bar-order reservations)))
                    {}))))

(defn- late? [reservation today-key]
  (and (= "SIGNED" (:status reservation))
       (neg? (compare (:endDate reservation) today-key))))

(def ^:private bar-colors
  "Bar color per kind, in lifecycle order (the legend's)."
  [["submitted" "bg-info"]
   ["approved" "bg-success"]
   ["signed" "bg-slate-500"]
   ["late" "bg-red-500"]])

(defn- bar-kind [reservation today-key]
  (cond
    (late? reservation today-key) "late"
    (= "SIGNED" (:status reservation)) "signed"
    (= "APPROVED" (:status reservation)) "approved"
    :else "submitted"))

(def ^:private released-line-style
  "Dashed light red: overdue, but no longer counted as blocking."
  {:background-image "repeating-linear-gradient(90deg, var(--color-red-300) 0 6px, transparent 6px 10px)"})

(defn- user-name [{:keys [firstname lastname]}]
  (str firstname (when lastname (str " " lastname))))

(defn- span-style
  "Position and width of the days from `start` to `end` (\"yyyy-MM-dd\"),
   clipped to the shown days. Nil when outside."
  [first-day day-count start end]
  (let [index #(date-fns/differenceInCalendarDays (date-from-iso %) first-day)
        from (max 0 (index start))
        to (min (dec day-count) (index end))]
    (when (<= from to)
      {:left (* from day-width)
       :width (* (inc (- to from)) day-width)})))

(defui DayCells
  "One cell per day, highlighting weekends and today."
  [{:keys [days today-key class-name render]}]
  ($ :<>
     (for [day days
           :let [k (cal/day-key day)]]
       ($ :div {:key k
                :data-day k
                :class-name (cn "w-10 shrink-0 border-r flex items-center justify-center tabular-nums"
                                (when (date-fns/isWeekend day) "bg-muted")
                                (when (= k today-key) "bg-blue-100")
                                class-name)}
          (when render (render day k))))))

(defui LabelCell
  [{:keys [class-name children]}]
  ($ :div {:class-name (cn "sticky left-0 z-20 w-56 shrink-0 bg-background px-3 flex items-center"
                           class-name)}
     children))

(defui Row
  [{:keys [class-name data-test-id children]}]
  ($ :div {:class-name (cn "flex border-b" class-name)
           :data-test-id data-test-id}
     children))

(defui WeekRow
  "ISO week numbers, each spanning its shown days."
  [{:keys [days]}]
  (let [[t] (useTranslation)]
    ($ Row {:class-name "h-9 text-sm text-muted-foreground"}
       ($ LabelCell {:class-name "justify-end"} (t "calendar.week-number"))
       (for [week-days (partition-by date-fns/getISOWeek days)
             :let [week (date-fns/getISOWeek (first week-days))]]
         ($ :div {:key week
                  :class-name "shrink-0 border-l px-2 flex items-center"
                  :style {:width (* day-width (count week-days))}}
            week)))))

(defui DayRow
  [{:keys [days today-key]}]
  (let [[t] (useTranslation)]
    ($ Row {:class-name "h-12 border-b-4 font-semibold"}
       ($ LabelCell (t "timeline.date"))
       (for [day days
             :let [k (cal/day-key day)]]
         ($ :div {:key k
                  :data-day k
                  :class-name (cn "w-10 shrink-0 border-r flex items-center justify-center text-sm"
                                  (when (= 1 (date-fns/getDate day)) "border-l-2")
                                  (if (= k today-key)
                                    "bg-foreground text-background"
                                    (when (date-fns/isWeekend day) "bg-muted")))}
            (date-fns/getDate day))))))

(defui QuantityRow
  "A value per day from today on, negative ones in red."
  [{:keys [label days today-key value-at class-name data-test-id]}]
  ($ Row {:class-name (cn "h-10" class-name) :data-test-id data-test-id}
     ($ LabelCell label)
     ($ DayCells {:days days
                  :today-key today-key
                  :render (fn [_ k]
                            (when-let [value (value-at k)]
                              ($ :span {:class-name (when (neg? value) "text-red-600")}
                                 value)))})))

(defui AvailableRow
  [{:keys [days today-key value-at total]}]
  (let [[t] (useTranslation)]
    ($ Row {:class-name "h-12 font-semibold" :data-test-id "timeline-available"}
       ($ LabelCell
          ($ :span {:class-name "flex w-full justify-between gap-2"}
             (t "timeline.available")
             ($ :span {:class-name "tabular-nums text-muted-foreground"
                       :title (t "timeline.total")
                       :data-test-id "timeline-available-total"}
                total)))
       ($ DayCells {:days days
                    :today-key today-key
                    :render (fn [_ k]
                              (when-let [value (value-at k)]
                                ($ :span {:class-name (cn "inline-block min-w-7 rounded px-1.5 text-center text-sm"
                                                          (cond
                                                            (neg? value) "bg-red-100 text-red-700"
                                                            (zero? value) "bg-amber-100 text-amber-700"
                                                            :else "bg-green-100 text-green-700"))}
                                   value)))}))))

(defui BarDetails
  "Period and user's contact of a reservation, and whether the user is a
   stranger to the group."
  [{:keys [reservation group-label]}]
  (let [[t] (useTranslation)
        {:keys [startDate endDate user foreign]} reservation
        {:keys [email phone]} user
        line (fn [icon content]
               ($ :div {:class-name "flex items-center gap-2"}
                  ($ icon {:class-name "size-4 shrink-0 text-muted-foreground"})
                  content))]
    ($ :div {:class-name "flex flex-col gap-1.5"}
       ($ :div {:class-name "font-semibold"} (user-name user))
       (line CalendarRange
             ($ :span (format-date t (date-from-iso startDate))
                " – "
                (format-date t (date-from-iso endDate))))
       (when email
         (line Mail ($ :a {:href (str "mailto:" email) :class-name "underline"} email)))
       (when phone
         (line Phone ($ :a {:href (str "tel:" phone) :class-name "underline"} phone)))
       (when foreign
         (line Info ($ :span {:data-test-id "timeline-reservation-foreign"}
                       (t "timeline.foreign" #js {:group group-label})))))))

(defui Bar
  "A reservation as a bar over its days, labelled above with the item's
   inventory code and the user at the start of its shown part. Late ones
   extend lighter to the end of the range, as their return is open, and dashed
   from when they no longer count as blocking. Clicking it shows its details."
  [{:keys [reservation group-label first-day day-count today-key]}]
  (let [[t] (useTranslation)
        [open? set-open!] (uix/use-state false)
        open! #(set-open! true)
        {:keys [startDate endDate releaseDate quantity user item foreign]} reservation
        late (late? reservation today-key)
        last-key (cal/day-key (date-fns/addDays first-day (dec day-count)))
        day-before #(cal/day-key (date-fns/subDays (date-from-iso %) 1))
        style (span-style first-day day-count startDate endDate)
        late-style (when late
                     (span-style first-day day-count
                                 (cal/day-key (date-fns/addDays (date-from-iso endDate) 1))
                                 (if releaseDate (day-before releaseDate) last-key)))
        released-style (when (and late releaseDate)
                         (span-style first-day day-count releaseDate last-key))
        segment (fn [style props]
                  ($ :div (merge props
                                 {:on-click open!
                                  :class-name (cn "absolute bottom-1 h-1.5 cursor-pointer" (:class-name props))
                                  :style (merge style (:style props))})))
        kind (bar-kind reservation today-key)
        color (get (into {} bar-colors) kind)]
    ($ Popover {:open open? :on-open-change set-open!}
       ($ :div {:class-name "relative h-8"
                :data-test-id "timeline-reservation"
                :data-kind kind}
          (when late-style
            (segment late-style {:class-name "bg-red-300"}))
          (when released-style
            (segment released-style {:style released-line-style
                                     :data-test-id "timeline-reservation-released"}))
          (when style
            (segment style {:class-name (cn "rounded" color)}))
          ($ PopoverAnchor {:asChild true}
             ($ :button {:type "button"
                         :on-click open!
                         :class-name "absolute bottom-2.5 flex cursor-pointer items-center gap-1 whitespace-nowrap text-sm"
                         :style {:left (:left (or style late-style released-style))}}
                (when item
                  ($ :span {:class-name (cn "rounded px-1 text-xs text-white" color)}
                     (:inventoryCode item)))
                ($ :span {:class-name "px-1"
                          :data-test-id "timeline-reservation-user"}
                   (when (> quantity 1) (str quantity "× "))
                   (user-name user))
                (when foreign
                  ($ Info {:class-name "size-4 text-muted-foreground"
                           :aria-label (t "timeline.foreign" #js {:group group-label})})))))
       ($ PopoverContent {:align "start"
                          :class-name "w-auto text-sm"
                          :data-test-id "timeline-reservation-details"}
          ($ BarDetails {:reservation reservation :group-label group-label})))))

(defui Legend []
  (let [[t] (useTranslation)]
    ($ :div {:class-name "ml-auto flex flex-wrap items-center gap-4 text-sm text-muted-foreground"}
       (for [[k color] bar-colors]
         ($ :span {:key k :class-name "flex items-center gap-1.5"}
            ($ :span {:class-name (cn "h-1.5 w-5 rounded" color)})
            (t (str "timeline.status." k))))
       ($ :span {:class-name "flex items-center gap-1.5"}
          ($ :span {:class-name "h-1.5 w-5" :style released-line-style})
          (t "timeline.status.released")))))

(defui GroupBars
  "The group's reservations shown in the range, one per line, each labelled
   with the user's name that jumps to its start date."
  [{:keys [label reservations days first-day today-key on-jump]}]
  (let [day-count (count days)
        last-key (cal/day-key (last days))
        first-key (cal/day-key first-day)
        shown (->> reservations
                   (filter (fn [{:keys [startDate endDate] :as r}]
                             (let [end (if (late? r today-key) last-key endDate)]
                               (and (<= (compare startDate last-key) 0)
                                    (>= (compare end first-key) 0))))))]
    (when (seq shown)
      ($ :div {:class-name "border-b"
               :data-test-id "timeline-group-reservations"}
         ($ :div {:class-name "flex h-8"}
            ($ LabelCell {:class-name "text-sm font-semibold text-muted-foreground"}
               label)
            ($ DayCells {:days days :today-key today-key}))
         (for [{:keys [id startDate user] :as reservation} shown]
           ($ :div {:key id :class-name "flex"}
              ($ LabelCell
                 ($ :button {:type "button"
                             :class-name "cursor-pointer truncate pl-3 text-left text-sm hover:underline"
                             :data-test-id "timeline-reservation-label"
                             :on-click #(on-jump startDate)}
                    (user-name user)))
              ($ :div {:class-name "relative"
                       :style {:width (* day-width day-count)}}
                 ($ :div {:class-name "absolute inset-0 flex"}
                    ($ DayCells {:days days :today-key today-key}))
                 ($ Bar {:reservation reservation
                         :group-label label
                         :first-day first-day
                         :day-count day-count
                         :today-key today-key}))))))))

(defui MonthSelect
  "Jumps to one of the months the days touch, showing the one in view."
  [{:keys [days month-key on-select]}]
  (let [[t i18n] (useTranslation)
        fmt (js/Intl.DateTimeFormat. (.-language i18n) #js {:month "long" :year "numeric"})
        month-keys (dedupe (map #(cal/day-key (date-fns/startOfMonth %)) days))]
    ($ Select {:value month-key
               :onValueChange on-select}
       ($ SelectTrigger {:class-name "w-44"
                         :aria-label (t "calendar.month")
                         :data-test-id "timeline-month"}
          ($ SelectValue))
       ($ SelectContent
          (for [k month-keys]
            ($ SelectItem {:key k :value k} (.format fmt (date-from-iso k))))))))

(defui page []
  (let [[t] (useTranslation)
        {:keys [today model]} (router/useLoaderData)
        {:keys [name borrowableQuantity availabilityChanges]} model
        today-date (date-from-iso today)
        min-day (date-fns/subDays today-date days-before-today)
        days (vec (date-fns/eachDayOfInterval
                   (cj {:start min-day
                        :end (date-fns/addMonths today-date months-after-today)})))
        scroll-ref (uix/use-ref nil)
        [left-index set-left-index!] (uix/use-state 0)
        month-key (cal/day-key (date-fns/startOfMonth (nth days left-index)))
        scroll-to! (fn [index]
                     (some-> @scroll-ref
                             (.scrollTo #js {:left (* index day-width) :behavior "smooth"})))
        scroll-to-day! (fn [k]
                         (scroll-to! (max 0 (date-fns/differenceInCalendarDays
                                             (date-from-iso k) min-day))))
        first-day (first days)
        groups (groups-of availabilityChanges)
        by-group (reservations-by-group availabilityChanges)
        group-label #(or (get-in % [:entitlementGroup :name]) (t "timeline.general-group"))
        in-quantity (fn [k day]
                      (some->> (change-at availabilityChanges day)
                               :groups
                               (some #(when (= k (group-key %)) %))
                               :inQuantity))
        available (fn [day]
                    (some->> (change-at availabilityChanges day)
                             :groups
                             (map :inQuantity)
                             (apply +)))
        row-props {:days days :today-key today}]

    ($ Card
       ($ CardHeader
          ($ CardTitle {:class-name "text-xl"} (t "timeline.title" #js {:name name})))
       ($ CardContent
          ($ :div {:class-name "rounded-md border"}
             ($ :div {:class-name "flex items-center gap-3 border-b p-3"}
                ($ MonthSelect {:days days
                                :month-key month-key
                                :on-select scroll-to-day!})
                ($ Button {:variant "outline"
                           :data-test-id "timeline-today"
                           :onClick #(scroll-to! 0)}
                   ($ CalendarCheck)
                   (t "timeline.today"))
                ($ Legend))
             ($ :div {:class-name "overflow-x-auto"
                      :ref scroll-ref
                      :on-scroll (fn [^js e]
                                   (set-left-index!
                                    (min (dec (count days))
                                         (js/Math.round (/ (.. e -target -scrollLeft) day-width)))))}
                ($ :div {:class-name "w-max min-w-full"}
                   ($ WeekRow {:days days})
                   ($ DayRow row-props)
                   (for [group groups
                         :let [k (group-key group)]]
                     ($ QuantityRow (merge row-props
                                           {:key k
                                            :label ($ :span {:class-name "flex w-full justify-between gap-2"}
                                                      ($ :span {:data-test-id "timeline-group-name"}
                                                         (group-label group))
                                                      ($ :span {:class-name "tabular-nums text-muted-foreground"
                                                                :title (t "timeline.quota")
                                                                :data-test-id "timeline-group-quota"}
                                                         (quota group)))
                                            :data-test-id "timeline-group"
                                            :value-at #(in-quantity k %)})))
                   ($ AvailableRow (assoc row-props
                                          :value-at available
                                          :total borrowableQuantity))
                   (for [group groups
                         :let [k (group-key group)]]
                     ($ GroupBars {:key k
                                   :label (group-label group)
                                   :reservations (get by-group k)
                                   :days days
                                   :first-day first-day
                                   :today-key today
                                   :on-jump scroll-to-day!})))))))))
