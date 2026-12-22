(ns leihs.lending.client.routes.pools.orders.edit.components.reservation-lines
  (:require
   ["@@/badge" :refer [Badge]]
   ["@@/button-group" :refer [ButtonGroup]]
   ["@@/customized/button" :refer [Button]]
   ["@@/customized/checkbox" :refer [Checkbox]]
   ["@@/dropdown-menu" :refer [DropdownMenu DropdownMenuContent
                               DropdownMenuItem DropdownMenuTrigger]]
   ["@@/table" :refer [Table TableBody TableCell TableHeader TableRow]]
   ["@@/tooltip" :refer [Tooltip TooltipContent TooltipTrigger]]
   ["lucide-react" :refer [CalendarArrowUp ChevronDown Info]]
   ["react-i18next" :refer [useTranslation]]
   ["react-router" :as router]
   [leihs.lending.client.components.entities.model-badge :refer [ModelBadge]]
   [leihs.lending.client.components.entities.inventory-image :refer [InventoryImage]]
   [leihs.lending.client.lib.date-utils :refer [date-from-iso duration-days
                                                format-weekday-date]]
   [leihs.lending.client.lib.utils :refer [cj jc]]
   [leihs.lending.client.routes.pools.orders.edit.components.availability-info
    :refer [AvailabilityDetails AvailableQuantity]]
   [uix.core :refer [$ defui use-id]]))

(defn line-key
  "Identifies a reservation line by the first of the reservations it groups."
  [line]
  (first (:reservationIds line)))

(defn group-lines
  "Date-range groups in chronological order, keeping the lines' order (by model
   name) within each group."
  [lines]
  (->> lines
       (sort-by (juxt :startDate :endDate))
       (partition-by (juxt :startDate :endDate))
       (map (fn [range-lines]
              {:start-date (:startDate (first range-lines))
               :end-date (:endDate (first range-lines))
               :lines range-lines}))))

(defui RangeRow
  "Heading of a date-range group, selecting all its lines at once.
   `on-apply` takes the range over into the add form unless `applied?`; no
   button without it."
  [{:keys [date-range selected? toggle! applied? on-apply]}]
  (let [[t] (useTranslation)
        checkbox-id (use-id)
        days (duration-days (:start-date date-range) (:end-date date-range))]
    ($ TableRow {:class-name "bg-muted hover:bg-muted border-muted-foreground/20 [&>td]:py-3"}
       ($ TableCell {:class-name "w-10"}
          ($ Checkbox {:id checkbox-id
                       :checked selected?
                       :data-test-id "select-range"
                       :on-checked-change toggle!}))
       ($ TableCell {:col-span 3}
          ($ :div {:class-name "flex items-center gap-2"}
             ($ :label {:html-for checkbox-id
                        :class-name "font-medium cursor-pointer"}
                (let [{:keys [start-date end-date]} date-range
                      start (format-weekday-date t (date-from-iso start-date))]
                  (if (= start-date end-date)
                    start
                    (t "orders.edit.date-range"
                       (cj {:startDate start
                            :endDate (format-weekday-date t (date-from-iso end-date))})))))
             (when on-apply
               ($ Button {:variant "outline"
                          :size "icon-sm"
                          :title (t "orders.edit.apply-range")
                          :aria-label (t "orders.edit.apply-range")
                          :data-test-id "apply-range"
                          :disabled applied?
                          :onClick on-apply}
                  ($ CalendarArrowUp)))))
       ($ TableCell {:class-name "text-center text-muted-foreground"}
          (t "orders.edit.ordered"))
       ($ TableCell {:class-name "pr-0 text-center text-muted-foreground"}
          (t "orders.edit.available"))
       ($ TableCell)
       ($ TableCell {:class-name "text-right"}
          ($ Badge {:class-name "bg-muted-foreground/60 text-background"}
             (t "orders.duration.days" (cj {:count days})))))))

(defui DeleteMenuItem
  "Menu item deleting reservations. Disabled when `blocked?` (it would delete all
   of the order's reservations), with an info icon explaining why."
  [{:keys [blocked? on-select data-test-id children]}]
  (let [[t] (useTranslation)]
    ($ DropdownMenuItem {:disabled blocked?
                         :onSelect on-select
                         :data-test-id data-test-id}
       children
       (when blocked?
         ($ Tooltip
            ($ TooltipTrigger {:as-child true}
               ($ :span {:class-name "ml-auto pointer-events-auto"
                         :data-test-id "delete-blocked-info"}
                  ($ Info)))
            ($ TooltipContent {:class-name "max-w-64"}
               (t "orders.edit.delete-all-hint")))))))

(defui LineRow
  [{:keys [line selected? previous-quantity toggle! on-edit on-swap-model on-delete delete-blocked?
           use-model-image]}]
  (let [[t] (useTranslation)
        {:keys [pool-id]} (jc (router/useParams))
        {:keys [model quantity availableQuantity totalAvailableQuantity]} line]
    ($ TableRow {:class-name "bg-muted/60 hover:bg-muted border-muted-foreground/20 [&>td]:py-1"
                 :data-test-id "reservation-line"}
       ($ TableCell {:class-name "w-10"}
          ($ Checkbox {:checked selected?
                       :data-test-id "select-line"
                       :aria-label (t "orders.edit.select-line")
                       :on-checked-change toggle!}))
       ($ TableCell {:class-name "w-16"}
          ($ InventoryImage {:entity model :use-image use-model-image}))
       ($ TableCell {:class-name "w-12"}
          ($ ModelBadge {:type (-> model :type)}))
       ($ TableCell {:class-name "w-full font-semibold whitespace-normal"}
          (:name model)
          (when previous-quantity
            ($ :div {:class-name "text-xs font-normal text-amber-700 dark:text-amber-500"
                     :data-test-id "merged-into-existing"}
               (t "orders.edit.merged-into-existing.line" (cj {:count previous-quantity})))))
       ($ TableCell {:class-name "w-20 min-w-20 text-center tabular-nums"}
          ($ Tooltip
             ($ TooltipTrigger {:as-child true}
                ($ :span {:data-test-id "line-quantity"} quantity))
             ($ TooltipContent (t "orders.edit.ordered"))))
       ($ TableCell {:class-name "w-16 min-w-16 pr-0 text-center"}
          ($ AvailableQuantity {:available-quantity availableQuantity}))
       ($ TableCell {:class-name "w-16 min-w-16 pl-0"}
          ($ AvailabilityDetails {:model model
                                  :quantity quantity
                                  :available-quantity availableQuantity
                                  :total-available-quantity totalAvailableQuantity}))
       ($ TableCell {:class-name "text-right"}
          ($ ButtonGroup {:class-name "ml-auto"}
             ($ Button {:variant "outline"
                        :data-test-id "edit-line"
                        :onClick on-edit}
                (t "orders.edit.line-actions"))
             ($ DropdownMenu
                ($ DropdownMenuTrigger {:asChild true}
                   ($ Button {:variant "outline"
                              :size "icon"
                              :aria-label (t "common.more-actions")
                              :title (t "common.more-actions")
                              :data-test-id "line-actions-menu"}
                      ($ ChevronDown)))
                ($ DropdownMenuContent {:align "end" :class-name "min-w-48"}
                   ($ DropdownMenuItem {:asChild true}
                      ($ :a {:href (str "/lending/" pool-id "/models/" (:id model) "/timeline"
                                        "?highlight=" (.join (cj (:reservationIds line)) ","))
                             :target "_blank"
                             :data-test-id "line-timeline"}
                         (t "orders.edit.line-timeline")))
                   ($ DropdownMenuItem {:onSelect on-swap-model
                                        :data-test-id "swap-line-model"}
                      (t "orders.edit.line-swap-model"))
                   ($ DeleteMenuItem {:blocked? delete-blocked?
                                      :on-select on-delete
                                      :data-test-id "delete-line"}
                      (t "orders.edit.line-delete")))))))))

(defui ReservationLines
  "The order's reservation lines, grouped by date range.
   `selected` is the set of selected line keys, `merged` maps line keys to the
   quantity a line held before the last template was added. `on-edit-line` opens a line's
   calendar, `on-swap-model-line` its model swap, `on-delete-line` deletes a line, `on-apply-range` gets a group's
   start and end date unless they equal `applied-range`, offered only when
   there are several groups. `use-model-image` loads a model's full-size image
   (see InventoryImage)."
  [{:keys [lines selected merged toggle! toggle-many! applied-range on-apply-range
           on-edit-line on-swap-model-line on-delete-line use-model-image]}]
  (let [[t] (useTranslation)
        groups (group-lines lines)
        several? (> (count groups) 1)]
    (if (empty? lines)
      ($ :div {:class-name "p-4 text-center text-sm text-muted-foreground"}
         (t "orders.edit.empty"))
      ($ :div {:class-name "flex flex-col gap-10"}
         (for [date-range groups
               :let [line-keys (map line-key (:lines date-range))]]
           ($ :div {:key (str (:start-date date-range) "_" (:end-date date-range))}
              ($ Table {:class-name "outline -outline-offset-1 outline-muted-foreground/20"}
                 ($ TableHeader
                    ($ RangeRow {:date-range date-range
                                 :selected? (every? selected line-keys)
                                 :toggle! #(toggle-many! line-keys %)
                                 :applied? (= applied-range [(:start-date date-range)
                                                             (:end-date date-range)])
                                 :on-apply (when several?
                                             #(on-apply-range (:start-date date-range)
                                                              (:end-date date-range)))}))
                 ($ TableBody
                    (for [line (:lines date-range)]
                      ($ LineRow {:key (line-key line)
                                  :line line
                                  :selected? (contains? selected (line-key line))
                                  :previous-quantity (get merged (line-key line))
                                  :toggle! #(toggle! (line-key line) %)
                                  :on-edit #(on-edit-line line)
                                  :on-swap-model #(on-swap-model-line line)
                                  :on-delete #(on-delete-line line)
                                  :delete-blocked? (= 1 (count lines))
                                  :use-model-image use-model-image}))))))))))
