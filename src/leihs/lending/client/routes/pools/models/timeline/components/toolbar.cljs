(ns leihs.lending.client.routes.pools.models.timeline.components.toolbar
  (:require
   ["@@/select" :refer [Select SelectContent SelectItem SelectTrigger
                        SelectValue]]
   ["@@/tabs" :refer [Tabs TabsList TabsTrigger]]
   ["date-fns" :as date-fns]
   ["react-i18next" :refer [useTranslation]]
   [leihs.lending.client.lib.calendar :as cal]
   [leihs.lending.client.lib.date-utils :refer [date-from-iso]]
   [uix.core :as uix :refer [$ defui]]))

(defui LayoutToggle
  [{:keys [layout on-change]}]
  (let [[t] (useTranslation)]
    ($ Tabs {:value layout :onValueChange on-change}
       ($ TabsList
          (for [k ["list" "compact"]]
            ($ TabsTrigger {:key k
                            :value k
                            :data-test-id (str "timeline-layout-" k)}
               (t (str "timeline.layout." k))))))))

(defui MonthSelect
  "Jumps to one of the months the days touch, showing the one in view. The
   page sets the month in view through `set-month-ref`, so scrolling renders
   only this."
  [{:keys [days set-month-ref on-select]}]
  (let [[t i18n] (useTranslation)
        fmt (js/Intl.DateTimeFormat. (.-language i18n) #js {:month "long" :year "numeric"})
        month-keys (dedupe (map #(cal/day-key (date-fns/startOfMonth %)) days))
        [month-key set-month-key!] (uix/use-state (first month-keys))
        _ (uix/use-effect
           (fn []
             (reset! set-month-ref set-month-key!)
             #(reset! set-month-ref nil))
           [set-month-ref])]
    ($ Select {:value month-key
               :onValueChange on-select}
       ($ SelectTrigger {:class-name "w-44"
                         :aria-label (t "calendar.month")
                         :data-test-id "timeline-month"}
          ($ SelectValue))
       ($ SelectContent
          (for [k month-keys]
            ($ SelectItem {:key k :value k} (.format fmt (date-from-iso k))))))))
