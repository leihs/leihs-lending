(ns leihs.lending.client.routes.pools.models.timeline.components.grid
  (:require
   ["cn" :refer [cn]]
   ["date-fns" :as date-fns]
   ["react-i18next" :refer [useTranslation]]
   [leihs.lending.client.lib.calendar :as cal]
   [leihs.lending.client.lib.date-utils :refer [date-from-iso]]
   [uix.core :as uix :refer [$ defui]]))

(def day-width
  "Width of a day column in px, matching `w-10`."
  40)

(def label-width
  "Width of the first column in px, matching `w-56`."
  224)

(defn span-style
  "Position and width of the days from `start` to `end` (\"yyyy-MM-dd\"),
   clipped to the shown days. Nil when outside."
  [first-day day-count start end]
  (let [index #(date-fns/differenceInCalendarDays (date-from-iso %) first-day)
        from (max 0 (index start))
        to (min (dec day-count) (index end))]
    (when (<= from to)
      {:left (* from day-width)
       :width (* (inc (- to from)) day-width)})))

(defn- past? [k today-key]
  (neg? (compare k today-key)))

(defui DayCells
  "One cell per day, highlighting weekends and today, hatching past days."
  [{:keys [days today-key class-name render]}]
  ($ :<>
     (for [day days
           :let [k (cal/day-key day)
                 past (past? k today-key)]]
       ($ :div {:key k
                :data-day k
                :data-past past
                :class-name (cn "w-10 shrink-0 border-r flex items-center justify-center tabular-nums"
                                (cond
                                  past "bg-hatched"
                                  (date-fns/isWeekend day) "bg-muted")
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
       ($ LabelCell
          ($ :span {:class-name "flex w-full justify-between gap-2"}
             (t "timeline.date")
             ($ :span {:class-name "text-sm font-normal text-muted-foreground"
                       :data-test-id "timeline-max-header"}
                (t "timeline.max"))))
       (for [day days
             :let [k (cal/day-key day)]]
         ($ :div {:key k
                  :data-day k
                  :class-name (cn "w-10 shrink-0 border-r flex items-center justify-center text-sm"
                                  (when (= 1 (date-fns/getDate day)) "border-l-2")
                                  (cond
                                    (= k today-key) "bg-foreground text-background"
                                    (past? k today-key) "font-normal text-muted-foreground"
                                    (date-fns/isWeekend day) "bg-muted"))}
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
