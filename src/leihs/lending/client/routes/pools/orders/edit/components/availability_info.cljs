(ns leihs.lending.client.routes.pools.orders.edit.components.availability-info
  (:require
   ["@@/popover" :refer [Popover PopoverContent PopoverTrigger]]
   ["@@/skeleton" :refer [Skeleton]]
   ["@@/tooltip" :refer [Tooltip TooltipContent TooltipTrigger]]
   ["lucide-react" :refer [Check TriangleAlert X]]
   ["react-i18next" :refer [useTranslation]]
   [leihs.lending.client.lib.utils :refer [cj]]
   [uix.core :refer [$ defui]]))

(defui ^:private AvailableQuantity
  "Quantity available to the user's groups, plus the one additionally
   available in other groups (dimmed when not needed)."
  [{:keys [quantity available-quantity total-available-quantity]}]
  ($ :div {:class-name "grid grid-cols-2 tabular-nums"}
     ($ :span {:class-name "text-right"
               :data-test-id "line-available-quantity"}
        available-quantity)
     (when (> total-available-quantity available-quantity)
       ($ :span {:class-name (str "text-right pr-2"
                                  (when (<= quantity available-quantity)
                                    " text-muted-foreground/50"))
                 :data-test-id "line-total-available-quantity"}
          (str "+" (- total-available-quantity available-quantity))))))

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
        total-difference (- total-available-quantity quantity)
        [icon class-name status]
        (cond
          (<= quantity available-quantity) [Check "text-success" "ok"]
          (<= quantity total-available-quantity) [Check "text-success" "other-groups"]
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
                ($ :dd {:class-name "text-right font-bold"} quantity))
             ($ StatusRow
                ($ :dt (t "orders.edit.available-in-period"))
                ($ :dd {:class-name "text-right"} available-quantity)
                (cond
                  (neg? available-quantity)
                  ($ Tooltip
                     ($ TooltipTrigger {:as-child true}
                        ($ TriangleAlert {:class-name "size-4 text-error"}))
                     ($ TooltipContent (t "orders.edit.pre-existing-overbooking")))

                  (not (neg? difference))
                  ($ StatusIcon {:ok? true})))
             (when (neg? difference)
               ($ StatusRow
                  ($ :dt (t "orders.edit.difference"))
                  ($ :dd {:class-name "text-right"} difference)
                  ($ StatusIcon {:ok? false})))
             (when (> total-available-quantity available-quantity)
               (let [unneeded-class (when (<= quantity available-quantity)
                                      " text-muted-foreground/50")]
                 ($ :<>
                    ($ StatusRow {:class-name "mt-3 border-t"}
                       ($ :dt {:class-name unneeded-class}
                          (t "orders.edit.available-in-other-groups"))
                       ($ :dd {:class-name (str "text-right" unneeded-class)}
                          (str "+" (- total-available-quantity available-quantity)))
                       (when (and (neg? difference) (not (neg? total-difference)))
                         ($ StatusIcon {:ok? true})))
                    (when (neg? total-difference)
                      ($ StatusRow
                         ($ :dt (t "orders.edit.difference"))
                         ($ :dd {:class-name "text-right"} total-difference)
                         ($ StatusIcon {:ok? false})))))))))))

(defui AvailabilityInfo
  "Availability of the ordered `quantity` of the `model`: the quantities
   available, and a status icon opening their details. Skeletons while the
   quantities are nil, an error message when `error?`."
  [{:keys [model quantity available-quantity total-available-quantity error?]}]
  (let [[t] (useTranslation)]
    ($ :div {:class-name "flex w-38 items-center justify-center"}
       (cond
         error?
         ($ :span {:class-name "text-xs text-error"
                   :data-test-id "line-availability-error"}
            (t "common.load-error"))

         (nil? available-quantity)
         ($ :<>
            ($ :div {:class-name "grid w-28 grid-cols-2"}
               ($ Skeleton {:class-name "h-4 w-6 justify-self-end rounded-sm bg-muted-foreground/15"}))
            ($ :div {:class-name "flex w-10 justify-center"}
               ($ Skeleton {:class-name "size-5 rounded-full bg-muted-foreground/15"})))

         :else
         ($ :<>
            ($ :div {:class-name "w-28"}
               ($ AvailableQuantity {:quantity quantity
                                     :available-quantity available-quantity
                                     :total-available-quantity total-available-quantity}))
            ($ :div {:class-name "w-10"}
               ($ AvailabilityStatus {:model-name (:name model)
                                      :quantity quantity
                                      :available-quantity available-quantity
                                      :total-available-quantity total-available-quantity
                                      :borrowable-quantity (:borrowableQuantity model)})))))))
