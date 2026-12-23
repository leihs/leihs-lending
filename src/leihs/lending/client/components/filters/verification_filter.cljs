(ns leihs.lending.client.components.filters.verification-filter
  (:require
   ["@@/customized/button" :refer [Button]]
   ["@@/dropdown-menu" :refer [DropdownMenu DropdownMenuCheckboxItem
                               DropdownMenuContent DropdownMenuTrigger]]
   ["lucide-react" :refer [ChevronDown]]
   ["react-i18next" :refer [useTranslation]]
   ["react-router" :as router]
   [leihs.lending.client.lib.verification :as verification]
   [uix.core :as uix :refer [$ defui]]))

(def ^:private label-keys
  {"NONE_REQUIRED" "components.filters.verification.none"
   "USER" "components.filters.verification.user"
   "USER_AND_MODEL" "components.filters.verification.user-and-model"})

(defui VerificationFilter
  "Multi-select of verification `levels`; `selected` are the effective ones
  (role default when the URL has none). None selected means all, shown as all
  ticked. Ticks show at once and follow `selected` once the page reloads."
  [{:keys [class-name levels selected]}]
  (let [[t] (useTranslation)
        [search-params set-search-params!] (router/useSearchParams)
        [current set-current!] (uix/use-state selected)
        _ (uix/use-effect #(set-current! selected) [selected])
        selected-set (if (seq current) (set current) (set levels))
        toggle! (fn [level checked?]
                  (let [checked (filter #(if (= % level) checked? (selected-set %))
                                        levels)
                        new-levels (if (= (count checked) (count levels)) [] checked)]
                    (set-current! new-levels)
                    (.set search-params verification/PARAM
                          (verification/param-value new-levels))
                    (.set search-params "page" "1")
                    (set-search-params! search-params)))
        trigger-label (cond
                        (= (count selected-set) (count levels))
                        (t "components.filters.verification.all")

                        (= (count selected-set) 1)
                        (t (label-keys (first selected-set)))

                        :else
                        (t "components.filters.verification.count"
                           #js {:count (count selected-set)}))]

    ($ DropdownMenu
       ($ DropdownMenuTrigger {:as-child true}
          ($ Button {:variant "outline"
                     :name verification/PARAM
                     :class-name (str "justify-between font-normal " class-name)}
             ($ :span {:class-name "truncate"} trigger-label)
             ($ ChevronDown {:class-name "opacity-50"})))
       ($ DropdownMenuContent {:align "start" :class-name "min-w-64"}
          (for [level levels]
            ($ DropdownMenuCheckboxItem
               {:key level
                :data-test-id level
                :checked (contains? selected-set level)
                :on-select #(.preventDefault %)
                :on-checked-change #(toggle! level %)}
               (t (label-keys level))))))))
