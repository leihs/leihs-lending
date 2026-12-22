(ns leihs.lending.client.routes.pools.models.timeline.page
  (:require
   ["@@/card" :refer [Card CardContent CardDescription CardHeader CardTitle]]
   ["@@/customized/button" :refer [Button]]
   ["lucide-react" :refer [CalendarCheck]]
   ["react-router" :as router]
   ["date-fns" :as date-fns]
   ["react-i18next" :refer [useTranslation]]
   [leihs.lending.client.lib.calendar :as cal]
   [leihs.lending.client.lib.date-utils :refer [date-from-iso]]
   [uix.core :as uix :refer [$ defui]]
   [leihs.lending.client.lib.utils :refer [cj]]
   [leihs.lending.client.routes.pools.models.timeline.components.bars :as bars]
   [leihs.lending.client.routes.pools.models.timeline.components.grid :as grid]
   [leihs.lending.client.routes.pools.models.timeline.components.overview :as overview]
   [leihs.lending.client.routes.pools.models.timeline.components.toolbar :as toolbar]
   [leihs.lending.client.routes.pools.models.timeline.data :as data]))

(def ^:private days-before-today
  "How far back the timeline goes."
  7)

(defui page []
  (let [[t] (useTranslation)
        {:keys [today model]} (router/useLoaderData)
        [search-params set-search-params!] (router/useSearchParams)
        layout (if (= "compact" (.get search-params "layout")) "compact" "list")
        set-layout! (fn [value]
                      (if (= "list" value)
                        (.delete search-params "layout")
                        (.set search-params "layout" value))
                      (set-search-params! search-params #js {:replace true
                                                             :preventScrollReset true}))
        highlight-param (.get search-params "highlight")
        highlight (set (some-> highlight-param (.split ",") js->clj))
        {:keys [id name borrowableQuantity availabilityChanges]} model
        today-date (date-from-iso today)
        min-day (date-fns/subDays today-date days-before-today)
        by-group (data/reservations-by-group availabilityChanges)
        reservations (mapcat val by-group)
        days (vec (date-fns/eachDayOfInterval
                   (cj {:start min-day
                        :end (data/range-end today-date reservations today)})))
        last-key (cal/day-key (last days))
        later-count (count (filter #(pos? (compare (:startDate %) last-key)) reservations))
        scroll-ref (uix/use-ref nil)
        frame-ref (uix/use-ref nil)
        slider-ref (uix/use-ref nil)
        set-month-ref (uix/use-ref nil)
        [visible-count set-visible-count!] (uix/use-state 0)
        _ (uix/use-effect
           (fn []
             (let [measure! (fn []
                              (when-let [el @scroll-ref]
                                (set-visible-count! (js/Math.floor (/ (- (.-clientWidth el) grid/label-width)
                                                                      grid/day-width)))))]
               (measure!)
               (.addEventListener js/window "resize" measure!)
               #(.removeEventListener js/window "resize" measure!)))
           [])
        month-key-at #(cal/day-key (date-fns/startOfMonth (nth days (max 0 (min % (dec (count days)))))))
        view-start #(if-let [el @scroll-ref] (/ (.-scrollLeft el) grid/day-width) 0)
        on-scroll (fn []
                    (let [start (view-start)
                          index (js/Math.round start)]
                      (some-> ^js @frame-ref .-style
                              (set! -left (str (* 100 (/ start (count days))) "%")))
                      (when-let [^js slider @slider-ref]
                        (.setAttribute slider "aria-valuenow" index)
                        (.setAttribute slider "aria-valuetext" (some-> (get days index) cal/day-key)))
                      (some-> @set-month-ref (apply [(month-key-at index)]))))
        scroll-to! (fn scroll-to!
                     ([index] (scroll-to! index true))
                     ([index smooth?]
                      (some-> @scroll-ref
                              (.scrollTo #js {:left (* index grid/day-width)
                                              :behavior (if smooth? "smooth" "instant")}))))
        _ (uix/use-effect
           (fn []
             (some-> @scroll-ref (.scrollTo #js {:left 0})))
           [id])
        _ (uix/use-effect
           (fn []
             (some-> @scroll-ref
                     (.querySelector "[data-highlighted=true]")
                     (.scrollIntoView #js {:block "center" :inline "center"})))
           [id highlight-param])
        scroll-to-day! (fn [k]
                         (scroll-to! (max 0 (date-fns/differenceInCalendarDays
                                             (date-from-iso k) min-day))))
        first-day (first days)
        groups (data/groups-of availabilityChanges)
        late-reservations (filter #(data/late? % today) reservations)
        group-label #(or (get-in % [:entitlementGroup :name]) (t "timeline.general-group"))
        in-quantity (fn [k day]
                      (some->> (data/change-at availabilityChanges day)
                               :groups
                               (some #(when (= k (data/group-key %)) %))
                               :inQuantity))
        available (fn [day]
                    (some->> (data/change-at availabilityChanges day)
                             :groups
                             (map :inQuantity)
                             (apply +)))
        row-props {:days days :today-key today}]

    ($ Card
       ($ CardHeader
          ($ CardTitle {:class-name "text-xl"} (t "timeline.title" #js {:name name}))
          ($ CardDescription {:data-test-id "timeline-borrowable"}
             (t "timeline.borrowable" #js {:quantity borrowableQuantity})))
       ($ CardContent
          ($ :div {:class-name "rounded-md border"}
             ($ :div {:class-name "flex items-center gap-3 border-b p-3"}
                ($ toolbar/MonthSelect {:days days
                                        :set-month-ref set-month-ref
                                        :on-select scroll-to-day!})
                ($ Button {:variant "outline"
                           :data-test-id "timeline-today"
                           :onClick #(scroll-to! 0)}
                   ($ CalendarCheck)
                   (t "timeline.today"))
                (when (pos? later-count)
                  ($ :span {:class-name "text-sm text-muted-foreground"
                            :data-test-id "timeline-later"}
                     (t "timeline.later" #js {:count later-count
                                              :date (date-from-iso last-key)})))
                ($ toolbar/LayoutToggle {:layout layout :on-change set-layout!})
                ($ bars/Legend {:late? (boolean (seq late-reservations))
                                :released? (boolean (some :releaseDate late-reservations))}))
             ($ overview/Overview {:days days
                                   :reservations reservations
                                   :highlight highlight
                                   :today-key today
                                   :available-at available
                                   :view-start view-start
                                   :frame-ref frame-ref
                                   :slider-ref slider-ref
                                   :visible-count visible-count
                                   :on-select (fn [index smooth?]
                                                (scroll-to! (max 0 (min index (- (count days) visible-count)))
                                                            smooth?))})
             ($ :div {:class-name "overflow-x-auto"
                      :ref scroll-ref
                      :data-test-id "timeline-scroll"
                      :on-scroll on-scroll}
                ($ :div {:class-name "w-max min-w-full"}
                   ($ grid/WeekRow {:days days})
                   ($ grid/DayRow row-props)
                   (for [group groups
                         :let [k (data/group-key group)]]
                     ($ grid/QuantityRow (merge row-props
                                                {:key k
                                                 :label ($ :span {:class-name "flex w-full justify-between gap-2"}
                                                           ($ :span {:data-test-id "timeline-group-name"}
                                                              (group-label group))
                                                           ($ :span {:class-name "tabular-nums text-muted-foreground"
                                                                     :title (t "timeline.quota")
                                                                     :data-test-id "timeline-group-quota"}
                                                              (data/quota group)))
                                                 :data-test-id "timeline-group"
                                                 :value-at #(in-quantity k %)})))
                   ($ grid/AvailableRow (assoc row-props
                                               :value-at available
                                               :total borrowableQuantity))
                   (for [group groups
                         :let [k (data/group-key group)]]
                     ($ bars/GroupBars {:key k
                                        :label (group-label group)
                                        :reservations (get by-group k)
                                        :layout layout
                                        :highlight highlight
                                        :days days
                                        :first-day first-day
                                        :today-key today
                                        :on-jump scroll-to-day!})))))))))
