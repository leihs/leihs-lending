(ns leihs.lending.client.routes.pools.orders.edit.components.category-tree
  (:require
   ["@@/input" :refer [Input]]
   ["@@/spinner" :refer [Spinner]]
   ["lucide-react" :refer [ChevronDown ChevronRight]]
   ["react-i18next" :refer [useTranslation]]
   [clojure.string :as str]
   [leihs.lending.client.lib.utils :refer [cj]]
   [uix.core :as uix :refer [$ defui]]))

(defn- matches? [term category]
  (str/includes? (str/lower-case (:name category)) (str/lower-case term)))

(defn- filter-tree
  "Categories matching `pred` with their whole subtree, plus their ancestors."
  [pred tree]
  (keep (fn [category]
          (if (pred category)
            category
            (when-let [children (seq (filter-tree pred (:children category)))]
              (assoc category :children children))))
        tree))

(defui ^:private CategoryNode
  [{:keys [category depth selected-id on-select expanded toggle! expand-all?]}]
  (let [[t] (useTranslation)
        {:keys [id name children]} category
        children? (seq children)
        open? (or expand-all? (contains? expanded id))
        selected? (= id selected-id)]
    ($ :li
       ($ :div {:class-name "flex items-center gap-1 py-1"
                :style {:padding-left (str (* depth 1.25) "rem")}}
          (if children?
            ($ :button {:type "button"
                        :class-name "flex size-5 shrink-0 items-center justify-center rounded hover:bg-background"
                        :aria-expanded open?
                        :aria-label (t "orders.catalog-dialog.subcategories" (cj {:name name}))
                        :data-test-id "category-toggle"
                        :on-click #(toggle! id)}
               ($ (if open? ChevronDown ChevronRight) {:class-name "size-4"}))
            ($ :span {:class-name "size-5 shrink-0"}))
          ($ :button {:type "button"
                      :class-name (str "text-left hover:underline"
                                       (when selected? " font-bold"))
                      :aria-pressed selected?
                      :data-test-id "category"
                      :on-click #(on-select (when-not selected? category))}
             name))
       (when (and children? open?)
         ($ :ul
            (for [child children]
              ($ CategoryNode {:key (:id child)
                               :category child
                               :depth (inc depth)
                               :selected-id selected-id
                               :on-select on-select
                               :expanded expanded
                               :toggle! toggle!
                               :expand-all? expand-all?})))))))

(defui CategoryTree
  "Category tree with a name filter. `use-tree` is a hook returning
   `{:data :ready? :error?}` with the root categories (`:id :name :children`).
   `on-select` gets the clicked category, or nil when clicking the selected one."
  [{:keys [use-tree selected on-select]}]
  (let [[t] (useTranslation)
        {tree :data ready? :ready? error? :error?} (use-tree)
        [term set-term!] (uix/use-state "")
        [expanded set-expanded!] (uix/use-state #{})
        toggle! (fn [id] (set-expanded! #((if (contains? % id) disj conj) % id)))
        filtering? (not (str/blank? term))
        categories (uix/use-memo
                    #(if filtering?
                       (filter-tree (partial matches? (str/trim term)) tree)
                       tree)
                    [filtering? term tree])]
    ($ :div {:class-name "flex min-h-0 flex-col gap-3"}
       ($ Input {:value term
                 :placeholder (t "orders.catalog-dialog.filter-categories")
                 :class-name "bg-background"
                 :data-test-id "category-filter"
                 :on-change #(set-term! (.. % -target -value))})
       ($ :div {:class-name "min-h-0 flex-1 overflow-y-auto"}
          (cond
            error? ($ :div {:class-name "p-2 text-sm text-error"} (t "common.load-error"))
            (not ready?) ($ :div {:class-name "flex justify-center p-4"} ($ Spinner))
            (empty? categories) ($ :div {:class-name "p-2 text-sm text-muted-foreground"}
                                   (t "orders.edit.search.no-results"))
            :else ($ :ul {:data-test-id "category-tree"}
                     (for [category categories]
                       ($ CategoryNode {:key (:id category)
                                        :category category
                                        :depth 0
                                        :selected-id (:id selected)
                                        :on-select on-select
                                        :expanded expanded
                                        :toggle! toggle!
                                        :expand-all? filtering?}))))))))
