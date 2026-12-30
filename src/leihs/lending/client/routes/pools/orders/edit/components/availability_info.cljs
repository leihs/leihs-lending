(ns leihs.lending.client.routes.pools.orders.edit.components.availability-info
  (:require
   ["@@/popover" :refer [Popover PopoverContent PopoverTrigger]]
   ["@@/skeleton" :refer [Skeleton]]
   ["@@/tooltip" :refer [Tooltip TooltipContent TooltipTrigger]]
   ["lucide-react" :refer [Check TriangleAlert X]]
   ["react-i18next" :refer [useTranslation]]
   [leihs.lending.client.lib.utils :refer [cj]]
   [uix.core :refer [$ defui]]))

(defn available-in-period-label
  "Tooltip of the quantity available in the period, naming the existing
   overbooking when it is negative."
  [t available-quantity]
  (if (neg? available-quantity)
    (t "orders.edit.available-in-period-overbooked" (cj {:count (- available-quantity)}))
    (t "orders.edit.available-in-period")))

(defui ^:private TotalAvailableQuantity
  "Total quantity including other groups in parentheses, when it differs from the
   one available to the user's groups (dimmed when not needed)."
  [{:keys [quantity available-quantity total-available-quantity]}]
  (let [[t] (useTranslation)]
    (when (not= total-available-quantity available-quantity)
      ($ :span {:class-name "-ml-1 pr-2"}
         ($ Tooltip
            ($ TooltipTrigger {:as-child true}
               ($ :span {:class-name (str "tabular-nums"
                                          (when (<= quantity available-quantity)
                                            " text-muted-foreground/50"))
                         :data-test-id "line-total-available-quantity"}
                  (str "(" total-available-quantity ")")))
            ($ TooltipContent (t "orders.edit.available-in-period-other-groups")))))))

(defui ^:private StatusIcon
  "Check when the ordered quantity is covered, else a cross."
  [{:keys [ok? class-name]}]
  (if ok?
    ($ Check {:class-name (str "size-5 text-success " class-name)})
    ($ X {:class-name (str "size-5 text-error " class-name)})))

(defui ^:private StatusRow
  "Row of the availability popover's list, aligned to its columns."
  [{:keys [class-name children]}]
  ($ :div {:class-name (str "col-span-3 grid grid-cols-subgrid items-center py-1 border-b " class-name)}
     children))

(defui ^:private AvailabilityStatus
  "Icon telling whether the line's quantity is available to the user's groups,
   only by taking items from other groups, or not at all. Opens a popover
   listing the numbers."
  [{:keys [model-name quantity available-quantity total-available-quantity borrowable-quantity]}]
  (let [[t] (useTranslation)
        difference (- available-quantity quantity)
        [icon class-name status]
        (cond
          (<= quantity available-quantity) [Check "text-success" "ok"]
          (<= quantity total-available-quantity) [X "text-error" "other-groups"]
          :else [X "text-error" "unavailable"])]
    ($ Popover
       ($ PopoverTrigger {:class-name (str "flex w-full justify-center cursor-pointer " class-name)
                          :data-test-id "line-availability-status"
                          :data-status status}
          ($ icon {:class-name "size-5"}))
       ($ PopoverContent {:align "end" :class-name "w-[420px] text-sm"}
          ($ :div {:class-name "font-semibold text-base"} model-name)
          (when (some? borrowable-quantity)
            ($ :div {:class-name "text-muted-foreground tabular-nums"}
               (t "orders.edit.borrowable" (cj {:quantity borrowable-quantity}))))
          ($ :dl {:class-name "grid grid-cols-[1fr_auto_auto] gap-x-6 mt-3 tabular-nums"}
             ($ StatusRow {:class-name "border-t"}
                ($ :dt (t "orders.edit.ordered"))
                ($ :dd {:class-name "text-right"} quantity))
             ($ StatusRow
                ($ :dt (t "orders.edit.available-in-period"))
                ($ :dd {:class-name "text-right"} available-quantity)
                (cond
                  (neg? available-quantity)
                  ($ Tooltip
                     ($ TooltipTrigger {:as-child true}
                        ($ TriangleAlert {:class-name "size-4 text-error"}))
                     ($ TooltipContent (t "orders.edit.already-overbooked" (cj {:count (- available-quantity)}))))

                  (not (neg? difference))
                  ($ StatusIcon {:ok? true})))
             (when (neg? difference)
               ($ StatusRow
                  ($ :dt (t "orders.edit.missing"))
                  ($ :dd {:class-name "text-right"} (- difference))
                  ($ StatusIcon {:ok? false}))))
          (when (= status "other-groups")
            ($ :p {:class-name "mt-3 text-muted-foreground"
                   :data-test-id "line-other-groups-info"}
               (t "orders.edit.fulfillable-from-other-groups"
                  (cj {:count (- difference)}))))))))

(defui AvailableQuantity
  "Quantity available to the user's groups. A skeleton while it is nil, an
   error message when `error?`."
  [{:keys [available-quantity error?]}]
  (let [[t] (useTranslation)]
    (cond
      error?
      ($ :span {:class-name "text-xs text-error"
                :data-test-id "line-availability-error"}
         (t "common.load-error"))

      (nil? available-quantity)
      ($ Skeleton {:class-name "mx-auto h-4 w-6 rounded-sm bg-muted-foreground/15"})

      :else
      ($ Tooltip
         ($ TooltipTrigger {:as-child true}
            ($ :span {:class-name "tabular-nums"
                      :data-test-id "line-available-quantity"}
               available-quantity))
         ($ TooltipContent (available-in-period-label t available-quantity))))))

(defui AvailabilityDetails
  "Total quantity including other groups and the status icon opening the
   details, right-aligned. A skeleton while the quantities are nil, nothing
   when `error?`."
  [{:keys [model quantity available-quantity total-available-quantity error?]}]
  (when-not error?
    ($ :div {:class-name "flex items-center justify-end"}
       (if (nil? available-quantity)
         ($ :div {:class-name "flex w-8 justify-center"}
            ($ Skeleton {:class-name "size-5 rounded-full bg-muted-foreground/15"}))
         ($ :<>
            ($ TotalAvailableQuantity {:quantity quantity
                                       :available-quantity available-quantity
                                       :total-available-quantity total-available-quantity})
            ($ :div {:class-name "w-8"}
               ($ AvailabilityStatus {:model-name (:name model)
                                      :quantity quantity
                                      :available-quantity available-quantity
                                      :total-available-quantity total-available-quantity
                                      :borrowable-quantity (:borrowableQuantity model)})))))))

(defui AvailabilityInfo
  "Availability of the ordered `quantity` of the `model`: the quantity
   available, centered, then the total and the status icon. Takes the props of
   AvailableQuantity and AvailabilityDetails."
  [props]
  ($ :div {:class-name "grid w-44 grid-cols-[1fr_auto_1fr] items-center gap-x-2"}
     ($ :div {:class-name "col-start-2 text-center"}
        ($ AvailableQuantity props))
     ($ AvailabilityDetails props)))
