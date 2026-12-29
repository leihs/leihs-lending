(ns leihs.lending.client.routes.pools.orders.edit.components.model-search-field
  (:require
   ["@@/combobox" :refer [Combobox ComboboxCollection ComboboxContent
                          ComboboxEmpty ComboboxGroup ComboboxInput
                          ComboboxItem ComboboxLabel ComboboxList]]
   ["@@/input-group" :refer [InputGroupAddon]]
   ["@@/tooltip" :refer [Tooltip TooltipContent TooltipTrigger]]
   ["lucide-react" :refer [Check Search X]]
   ["react-i18next" :refer [useTranslation]]
   [clojure.string :as str]
   [leihs.lending.client.components.entities.model-badge :refer [ModelBadge]]
   [leihs.lending.client.lib.hooks :as hooks]
   [leihs.lending.client.lib.roles :refer [use-group-manager?]]
   [leihs.lending.client.routes.pools.orders.edit.components.availability-info :refer [available-in-period-label]]
   [leihs.lending.client.routes.pools.orders.edit.data :as data]
   [uix.core :as uix :refer [$ defui]]))

(defui ^:private NumberWithTooltip
  "`children` with a tooltip showing `label`."
  [{:keys [label children]}]
  ($ Tooltip
     ($ TooltipTrigger {:as-child true}
        ($ :span children))
     ($ TooltipContent label)))

(defui ModelAvailability
  "\"available (total) | borrowable\" of a model, each number with a tooltip,
   the total only when it differs (dimmed when not needed), with a cross when
   fewer than `quantity` (default 1) are available, else a check."
  [{:keys [model quantity test-id]}]
  (let [[t] (useTranslation)
        {:keys [availableQuantity totalAvailableQuantity borrowableQuantity]} model
        quantity (or quantity 1)]
    ($ :span {:class-name "inline-flex shrink-0 items-center gap-1 tabular-nums"}
       ($ NumberWithTooltip {:label (available-in-period-label t availableQuantity)}
          availableQuantity)
       (when (not= totalAvailableQuantity availableQuantity)
         ($ :span {:class-name (when (>= availableQuantity quantity)
                                 "text-muted-foreground/50")}
            ($ NumberWithTooltip {:label (t "orders.edit.available-in-period-other-groups")}
               (str "(" totalAvailableQuantity ")"))))
       ($ :span {:class-name "text-muted-foreground"} "|")
       ($ NumberWithTooltip {:label (t "orders.edit.borrowable-total")}
          borrowableQuantity)
       ($ :span {:class-name "ml-1 size-5"}
          (if (< availableQuantity quantity)
            ($ X {:class-name "size-5 text-error"
                  :data-test-id test-id})
            ($ Check {:class-name "size-5 text-success"}))))))

(defn- unavailable? [{:keys [kind availableQuantity]}]
  (and (= kind :model) (< availableQuantity 1)))

(defui ResultItem
  [{:keys [item disabled?]}]
  (let [[t] (useTranslation)
        {:keys [kind type isPackage]} item]
    ($ ComboboxItem {:value item
                     :disabled disabled?
                     :class-name "items-start justify-between gap-4 pr-2"
                     :data-test-id "model-search-item"}
       ($ :span {:class-name "flex items-start gap-2"}
          (when (= kind :model)
            ($ :span {:class-name "w-10 shrink-0"}
               ($ ModelBadge {:type (if isPackage "Package" type)})))
          ($ :span {:class-name "font-medium"} (:name item)))
       (if (= kind :model)
         ($ ModelAvailability {:model item
                               :test-id "model-search-item-unavailable"})
         ($ :span {:class-name "shrink-0 text-xs text-muted-foreground"}
            (t "orders.edit.search.template"))))))

(defui ModelSearchField
  "Search field offering models and, to lending managers, templates as you
   type. `on-select` gets the chosen item (`:kind` is `:model` or
   `:template`)."
  [{:keys [date-range on-select]}]
  (let [[t] (useTranslation)
        group-manager? (use-group-manager?)
        [term set-term!] (uix/use-state "")
        [open? set-open!] (uix/use-state false)
        [debounced-term] (hooks/use-debounce (str/trim term) 300)
        search? (not (str/blank? debounced-term))
        {:keys [data ready?]} (data/use-model-search debounced-term date-range
                                                     (not group-manager?) search?)
        searching? (or (not= (str/trim term) debounced-term) (not ready?))
        groups (uix/use-memo
                (fn []
                  (->> data
                       (remove (comp empty? :items))
                       (map (fn [{:keys [label items]}]
                              #js {:value label :items (into-array items)}))
                       into-array))
                [data])
        unavailable-hint? (and group-manager?
                               (some unavailable? (mapcat :items data)))]
    ($ Combobox {:items groups
                 :filter nil
                 :value nil
                 :open (and open? (not (str/blank? term)))
                 :onOpenChange set-open!
                 :inputValue term
                 :onInputValueChange (fn [value ^js details]
                                       (when-not (= (.-reason details) "item-press")
                                         (set-term! value)))
                 :itemToStringLabel #(:name %)
                 :onValueChange (fn [item]
                                  (when item
                                    (set-term! "")
                                    (on-select item)))
                 :autoHighlight true}
       ($ ComboboxInput {:class-name "w-[300px]"
                         :showTrigger false
                         :placeholder (t "orders.edit.search-placeholder")
                         :data-test-id "new-reservation-term"}
          ($ InputGroupAddon ($ Search)))
       ($ ComboboxContent {:class-name "w-[400px]"}
          ($ ComboboxEmpty
             (if searching?
               (t "orders.edit.search.searching")
               (t "orders.edit.search.no-results")))
          ($ ComboboxList {:data-test-id "model-search-results"}
             (fn [^js group]
               ($ ComboboxGroup {:key (.-value group) :items (.-items group)}
                  ($ ComboboxLabel
                     (t (str "orders.edit.search." (name (.-value group)))))
                  ($ ComboboxCollection
                     (fn [item]
                       ($ ResultItem {:key (:id item)
                                      :item item
                                      :disabled? (and group-manager? (unavailable? item))}))))))
          (when unavailable-hint?
            ($ :div {:class-name "border-t px-2 py-1.5 text-xs text-muted-foreground"
                     :data-test-id "no-overbooking-hint"}
               (t "orders.edit.no-overbooking")))))))
