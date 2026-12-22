(ns leihs.lending.client.routes.pools.models.timeline.components.overview
  (:require
   ["cn" :refer [cn]]
   ["date-fns" :as date-fns]
   ["react-i18next" :refer [useTranslation]]
   [leihs.lending.client.lib.calendar :as cal]
   [leihs.lending.client.lib.date-utils :refer [date-from-iso]]
   [uix.core :as uix :refer [$ defui]]
   [leihs.lending.client.routes.pools.models.timeline.data :as data]))

(defn- day-totals
  "Per shown day, the reservations' summed quantity running on it, late ones
   until the end of the range."
  [reservations first-day day-count today-key]
  (let [index #(date-fns/differenceInCalendarDays (date-from-iso %) first-day)]
    (->> reservations
         (reduce (fn [diffs {:keys [startDate endDate quantity] :as reservation}]
                   (let [from (max 0 (index startDate))
                         to (if (data/late? reservation today-key)
                              (dec day-count)
                              (min (dec day-count) (index endDate)))]
                     (if (<= from to)
                       (-> diffs
                           (update from + (or quantity 1))
                           (update (inc to) - (or quantity 1)))
                       diffs)))
                 (vec (repeat (inc day-count) 0)))
         (reductions +)
         (take day-count)
         vec)))

(defn- marked-runs
  "[first index, days] of each run of consecutive marked days."
  [marks]
  (->> (map-indexed vector marks)
       (partition-by second)
       (filter (comp second first))
       (map (fn [run] [(ffirst run) run]))))

(defui Overview
  "The whole range at a glance: per day the running reservations (darker for
   more), overbooked days red and fully booked amber in the bottom third, highlighted reservations'
   timeframes underlined. A frame shows the days in view; drag it, click beside it or
   use the arrow keys to move the view. `view-start` gives the (fractional)
   index of the first day in view; the page moves `frame-ref` and updates
   `slider-ref` while scrolling, without rendering. `on-select` gets the first
   day's index and whether to scroll smoothly."
  [{:keys [days reservations highlight today-key available-at view-start frame-ref slider-ref
           visible-count on-select]}]
  (let [[t i18n] (useTranslation)
        day-count (count days)
        totals (day-totals reservations (first days) day-count today-key)
        marks (map pos? (day-totals (filter (comp highlight :id) reservations)
                                    (first days) day-count today-key))
        max-total (apply max 1 totals)
        percent #(str (* 100 (/ % day-count)) "%")
        grab-ref (uix/use-ref nil)
        day-at (fn [^js e]
                 (let [rect (.. e -currentTarget getBoundingClientRect)]
                   (* day-count (/ (- (.-clientX e) (.-left rect))
                                   (.-width rect)))))
        on-pointer-down (fn [^js e]
                          (.setPointerCapture (.-currentTarget e) (.-pointerId e))
                          (let [day (day-at e)
                                start (view-start)
                                inside (<= start day (+ start visible-count))
                                grab (if inside (- day start) (/ visible-count 2))]
                            (reset! grab-ref {:grab grab :x (.-clientX e) :dragging inside})
                            (when-not inside (on-select (- day grab) true))))
        on-pointer-move (fn [^js e]
                          (when-let [{:keys [grab x dragging]} @grab-ref]
                            (when (or dragging (< 4 (js/Math.abs (- (.-clientX e) x))))
                              (reset! grab-ref (assoc @grab-ref :dragging true))
                              (on-select (- (day-at e) grab) false))))
        on-pointer-up #(reset! grab-ref nil)
        on-key-down (fn [^js e]
                      (when-let [delta (case (.-key e)
                                         "ArrowLeft" -7
                                         "ArrowRight" 7
                                         "PageUp" (- visible-count)
                                         "PageDown" visible-count
                                         "Home" (- day-count)
                                         "End" day-count
                                         nil)]
                        (.preventDefault e)
                        (on-select (+ (js/Math.round (view-start)) delta) true)))
        start (view-start)
        month-fmt (js/Intl.DateTimeFormat. (.-language i18n) #js {:month "short"})]
    ($ :div {:class-name "flex border-b py-2"
             :data-test-id "timeline-overview"}
       ($ :div {:class-name "w-56 shrink-0 px-3 text-sm text-muted-foreground"}
          (t "timeline.overview"))
       ($ :div {:class-name "relative mr-3 flex-1"}
          ($ :div {:ref slider-ref
                   :class-name "relative flex h-5 cursor-pointer touch-none select-none overflow-hidden rounded-sm bg-muted focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-ring"
                   :title (t "timeline.overview-hint")
                   :role "slider"
                   :tab-index 0
                   :aria-label (t "timeline.overview")
                   :aria-valuemin 0
                   :aria-valuemax (max 0 (- day-count visible-count))
                   :aria-valuenow (js/Math.round start)
                   :aria-valuetext (some-> (get days (js/Math.round start)) cal/day-key)
                   :on-pointer-down on-pointer-down
                   :on-pointer-move on-pointer-move
                   :on-pointer-up on-pointer-up
                   :on-pointer-cancel on-pointer-up
                   :on-key-down on-key-down}
             (for [[i day] (map-indexed vector days)
                   :let [k (cal/day-key day)
                         available (available-at k)
                         total (nth totals i)
                         state (cond
                                 (and available (neg? available)) "overbooked"
                                 (and available (zero? available) (pos? total)) "full")]]
               ($ :div {:key k
                        :class-name "relative h-full flex-1"
                        :data-day k
                        :data-state state}
                  ($ :div {:class-name "absolute inset-0 bg-slate-500"
                           :style {:opacity (/ total max-total)}})
                  (when state
                    ($ :div {:class-name (cn "absolute inset-x-0 bottom-0 h-1/3"
                                             (if (= "overbooked" state) "bg-red-500/50" "bg-amber-400/50"))}))))
             ($ :div {:ref frame-ref
                      :class-name "pointer-events-none absolute inset-y-0 rounded-sm border-2 border-foreground/70 bg-background/20"
                      :style {:left (percent start)
                              :width (percent visible-count)}}))
          ($ :div {:class-name "relative h-2"}
             (for [[from run] (marked-runs marks)]
               ($ :div {:key from
                        :class-name "absolute top-0.5 h-1 rounded-full bg-blue-300"
                        :data-test-id "timeline-overview-highlight"
                        :style {:left (percent from) :width (percent (count run))}})))
          ($ :div {:class-name "relative h-4 text-xs text-muted-foreground"}
             (for [[i day] (map-indexed vector days)
                   :when (= 1 (.getDate day))]
               ($ :span {:key i
                         :class-name "absolute border-l pl-1"
                         :style {:left (percent i)}}
                  (.format month-fmt day))))))))
