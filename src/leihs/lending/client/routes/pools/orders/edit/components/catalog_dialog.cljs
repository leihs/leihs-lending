(ns leihs.lending.client.routes.pools.orders.edit.components.catalog-dialog
  (:require
   ["@@/customized/button" :refer [Button]]
   ["@@/dialog" :refer [Dialog DialogClose DialogContent DialogDescription
                        DialogFooter DialogHeader DialogTitle]]
   ["@@/input" :refer [Input]]
   ["@@/select" :refer [Select SelectContent SelectItem SelectTrigger
                        SelectValue]]
   ["@@/spinner" :refer [Spinner]]
   ["@@/table" :refer [Table TableBody TableCell TableRow]]
   ["@@/tooltip" :refer [Tooltip TooltipContent TooltipTrigger]]
   ["lucide-react" :refer [ListX]]
   ["react-i18next" :refer [useTranslation]]
   [clojure.string :as str]
   [leihs.lending.client.components.entities.model-badge :refer [ModelBadge]]
   [leihs.lending.client.components.entities.inventory-image :refer [InventoryImage]]
   [leihs.lending.client.lib.date-utils :refer [date-from-iso]]
   [leihs.lending.client.lib.hooks :as hooks]
   [leihs.lending.client.lib.roles :refer [use-group-manager?]]
   [leihs.lending.client.lib.utils :refer [cj]]
   [leihs.lending.client.routes.pools.orders.edit.components.category-tree :refer [CategoryTree]]
   [leihs.lending.client.routes.pools.orders.edit.components.model-search-field :refer [ModelAvailability]]
   [leihs.lending.client.provider.action-error-provider :refer [use-show-error]]
   [leihs.lending.client.routes.pools.orders.edit.data :as data]
   [promesa.core :as p]
   [uix.core :as uix :refer [$ defui]]))

(defui ^:private ModelRow
  [{:keys [model quantity current? busy? disabled? on-select]}]
  (let [[t] (useTranslation)
        group-manager? (use-group-manager?)
        unavailable? (< (:availableQuantity model) quantity)
        blocked? (and unavailable? group-manager?)
        select-button ($ Button {:variant "outline"
                                 :disabled (or current? disabled? blocked?)
                                 :loading busy?
                                 :title (when current? (t "orders.catalog-dialog.current-model"))
                                 :data-test-id "catalog-model-select"
                                 :onClick #(on-select model)}
                         (t "orders.catalog-dialog.select"))]
    ($ TableRow {:class-name "bg-muted/60 hover:bg-muted border-muted-foreground/20 [&>td]:py-1"
                 :data-test-id "catalog-model"
                 :data-unavailable unavailable?}
       ($ TableCell {:class-name "w-16"}
          ($ InventoryImage {:entity model :use-image data/use-model-image}))
       ($ TableCell {:class-name "w-12"}
          ($ ModelBadge {:type (if (:isPackage model) "Package" (:type model))}))
       ($ TableCell {:class-name "w-full font-semibold whitespace-normal"}
          (:name model))
       ($ TableCell {:class-name "text-right"}
          ($ ModelAvailability {:model model
                                :quantity quantity
                                :test-id "catalog-model-unavailable"}))
       ($ TableCell {:class-name "text-right"}
          (if blocked?
            ($ Tooltip
               ($ TooltipTrigger {:as-child true}
                  ($ :span {:class-name "inline-block"
                            :tab-index 0
                            :data-test-id "no-overbooking-hint"}
                     select-button))
               ($ TooltipContent (t "orders.edit.no-overbooking")))
            select-button)))))

(defn- model-rows
  "Rows for `models`."
  [models {:keys [quantity current-model-id selecting-id disabled? on-select]}]
  (for [model models]
    ($ ModelRow {:key (:id model)
                 :model model
                 :quantity quantity
                 :current? (= (:id model) current-model-id)
                 :busy? (= (:id model) selecting-id)
                 :disabled? disabled?
                 :on-select on-select})))

(defui ^:private ModelPage
  "Rows of a page after the first one."
  [{:keys [term category page date-range available-quantity row-opts]}]
  (let [[t] (useTranslation)
        {:keys [data ready? error?]}
        (data/use-catalog-models term category page date-range
                                 available-quantity true)]
    (cond
      error? ($ TableRow
                ($ TableCell {:col-span 5 :class-name "text-center text-sm text-error"}
                   (t "common.load-error")))
      ready? ($ :<> (model-rows (:items data) row-opts))
      :else ($ TableRow
               ($ TableCell {:col-span 5 :class-name "text-center"}
                  ($ Spinner))))))

(defui ^:private ModelList
  [{:keys [term category date-range quantity only-available? current-model-id
           selecting-id on-select]}]
  (let [[t] (useTranslation)
        [debounced-term] (hooks/use-debounce (str/trim term) 300)
        search-term (when-not (str/blank? debounced-term) debounced-term)
        available-quantity (when only-available? quantity)
        filters [search-term (:id category) available-quantity]
        [pages set-pages!] (uix/use-state {:filters filters :count 1})
        page-count (if (= filters (:filters pages)) (:count pages) 1)
        enabled? (every? some? (vals date-range))
        {first-page :data ready? :ready? fetching? :fetching? error? :error?}
        (data/use-catalog-models search-term category 1 date-range
                                 available-quantity enabled?)
        {last-page :data last-ready? :ready? last-fetching? :fetching?}
        (data/use-catalog-models search-term category page-count date-range
                                 available-quantity enabled?)
        searching? (or (not= (str/trim term) debounced-term) (not ready?) fetching?)
        total (:total-count first-page)
        loaded (+ (* (dec page-count) data/catalog-page-size)
                  (count (:items last-page)))
        row-opts {:quantity quantity
                  :current-model-id current-model-id
                  :selecting-id selecting-id
                  :disabled? (or (some? selecting-id) searching?)
                  :on-select on-select}
        rows (model-rows (:items first-page) row-opts)]
    ($ :div {:class-name "relative min-h-0 flex-1 overflow-y-auto"}
       (when searching?
         ($ :div {:class-name "absolute inset-0 z-10 flex items-center justify-center bg-background/60"
                  :aria-busy true}
            ($ Spinner)))
       (cond
         error? ($ :div {:class-name "p-4 text-center text-sm text-error"}
                   (t "common.load-error"))
         (and ready? (empty? (:items first-page)))
         ($ :div {:class-name "p-4 text-center text-sm text-muted-foreground"}
            (t "orders.edit.search.no-results"))
         :else ($ :<>
                  ($ Table
                     ($ TableBody {:class-name "outline -outline-offset-1 outline-muted-foreground/20"
                                   :data-test-id "catalog-models"}
                        rows
                        (for [page (range 2 (inc page-count))]
                          ($ ModelPage {:key page
                                        :term search-term
                                        :category category
                                        :page page
                                        :date-range date-range
                                        :available-quantity available-quantity
                                        :row-opts row-opts}))))
                  (when (and (not searching?) last-ready? (not last-fetching?))
                    ($ :div {:class-name "flex items-center justify-center gap-4 p-4"}
                       ($ :span {:class-name "text-sm text-muted-foreground"
                                 :data-test-id "catalog-models-count"}
                          (if total
                            (t "orders.catalog-dialog.models-count"
                               (cj {:loaded loaded :total total}))
                            (t "orders.catalog-dialog.models-loaded"
                               (cj {:count loaded}))))
                       (when (:has-next-page? last-page)
                         ($ Button {:variant "outline"
                                    :data-test-id "catalog-load-more"
                                    :onClick #(set-pages! {:filters filters
                                                           :count (inc page-count)})}
                            (t "orders.catalog-dialog.load-more"))))))))))

(defui CatalogDialog
  "Picks a model by browsing the category tree, showing the models' availability
   over `date-range` (`:start-date :end-date :user-id`) for `quantity` items.
   `on-select` gets the model and returns a promise; the dialog closes once it
   resolves and shows the error when it rejects. `current-model-id` is shown but can't be selected."
  [{:keys [title date-range quantity current-model-id open? set-open! on-select]}]
  (let [[t] (useTranslation)
        show-error! (use-show-error)
        [category set-category!] (uix/use-state nil)
        [term set-term!] (uix/use-state "")
        [only-available? set-only-available!] (uix/use-state false)
        [selecting-id set-selecting-id!] (uix/use-state nil)
        reset-filters! (fn []
                         (set-category! nil)
                         (set-term! "")
                         (set-only-available! false))
        close! (fn []
                 (reset-filters!)
                 (set-open! false))
        select! (fn [model]
                  (set-selecting-id! (:id model))
                  (-> (on-select model)
                      (p/then (fn [_] (close!)))
                      (p/catch show-error!)
                      (p/finally (fn [_ _] (set-selecting-id! nil)))))
        format-date #(t "common.date.formatDate" (cj {:val (date-from-iso %)}))]

    ($ Dialog {:open open?
               :on-open-change #(cond
                                  % (set-open! true)
                                  (nil? selecting-id) (close!))}
       ($ DialogContent {:class-name "flex h-[calc(100dvh-4rem)] flex-col sm:max-w-[1100px]"
                         :data-test-id "catalog-dialog"}
          ($ DialogHeader
             ($ DialogTitle {:class-name "flex flex-wrap gap-x-4 text-xl font-normal"}
                title
                ($ :span {:class-name "font-bold"}
                   (str (format-date (:start-date date-range))
                        " – "
                        (format-date (:end-date date-range)))))
             ($ DialogDescription {:class-name "sr-only"}
                (t "orders.catalog-dialog.description")))

          ($ :div {:class-name "grid min-h-0 flex-1 grid-cols-[minmax(200px,1fr)_3fr] overflow-hidden rounded-md border"}
             ($ :div {:class-name "flex min-h-0 flex-col border-r bg-muted p-4"}
                ($ CategoryTree {:use-tree data/use-category-tree
                                 :selected category
                                 :on-select set-category!}))
             ($ :div {:class-name "flex min-h-0 flex-col gap-3 p-4"}
                ($ :div {:class-name "flex flex-wrap items-center gap-2"}
                   ($ Input {:value term
                             :placeholder (t "orders.catalog-dialog.filter-models")
                             :class-name "w-auto flex-1"
                             :data-test-id "catalog-model-filter"
                             :on-change #(set-term! (.. % -target -value))})
                   ($ Select {:value (if only-available? "available" "all")
                              :onValueChange #(set-only-available! (= % "available"))}
                      ($ SelectTrigger {:class-name "w-64"
                                        :data-test-id "catalog-availability-filter"}
                         ($ SelectValue))
                      ($ SelectContent
                         ($ SelectItem {:value "available"}
                            (t "orders.catalog-dialog.only-available"))
                         ($ SelectItem {:value "all"}
                            (t "orders.catalog-dialog.all-models"))))
                   ($ Button {:variant "outline"
                              :size "icon"
                              :title (t "orders.catalog-dialog.reset-filters")
                              :aria-label (t "orders.catalog-dialog.reset-filters")
                              :data-test-id "catalog-reset-filters"
                              :onClick reset-filters!}
                      ($ ListX)))
                ($ ModelList {:term term
                              :category category
                              :date-range date-range
                              :quantity quantity
                              :only-available? only-available?
                              :current-model-id current-model-id
                              :selecting-id selecting-id
                              :on-select select!})))

          ($ DialogFooter
             ($ DialogClose {:as-child true}
                ($ Button {:type "button"
                           :variant "outline"
                           :disabled (some? selecting-id)}
                   (t "common.cancel"))))))))
