(ns leihs.lending.client.routes.pools.contracts.components.table.contract-row
  (:require
   ["@@/button-group" :refer [ButtonGroup]]
   ["@@/customized/button" :refer [Button]]
   ["@@/dropdown-menu" :refer [DropdownMenu DropdownMenuContent
                               DropdownMenuItem DropdownMenuTrigger]]
   ["@@/table" :refer [TableCell TableRow]]
   ["lucide-react" :refer [ChevronDown]]
   ["react-i18next" :refer [useTranslation]]
   ["react-router" :as router]
   ["sonner" :refer [toast]]
   [clojure.string :refer [lower-case]]
   [leihs.lending.client.components.entities.user-popover :refer [UserPopover]]
   [leihs.lending.client.lib.date-utils :refer [date-time-from-iso duration-days format-date]]
   [leihs.lending.client.lib.utils :refer [jc]]
   [uix.core :as uix :refer [$ defui]]))

(defn- max-duration
  "Longest reservation of the contract in days, or nil without reservations."
  [reservations]
  (some->> reservations
           (keep #(duration-days (:startDate %) (:endDate %)))
           seq
           (apply max)))

(defui ContractRow [{:keys [contract use-user-details]}]
  (let [[t] (useTranslation)
        {:keys [pool-id]} (jc (router/useParams))
        contract-url (str "/lending/" pool-id "/contracts/" (:id contract))
        user (:user contract)
        name (str (:firstname user) " " (:lastname user))
        state (:state contract)
        reservations (:reservations contract)
        quantity (reduce + (map #(or (:quantity %) 0) reservations))
        days (max-duration reservations)
        not-available #(.. toast (message (t "common.action-not-available")))
        contract-link (fn [content]
                        ($ :a {:href contract-url
                               :target "_blank"
                               :rel "noopener"
                               :data-test-id "show-contract"}
                           content))]

    ($ TableRow {:class-name "border-l-4 border-l-transparent odd:bg-muted/50 odd:hover:bg-muted odd:has-aria-expanded:bg-muted"}

       ($ TableCell
          ($ UserPopover {:user user
                          :name name
                          :use-details use-user-details
                          :test-id "contract-user-popover-trigger"}))

       ($ TableCell
          (format-date t (date-time-from-iso (:createdAt contract))))

       ($ TableCell {:class-name "text-center"
                     :data-test-id "contract-quantity"}
          quantity)

       ($ TableCell {:data-test-id "contract-duration"}
          (if days
            (t "contracts.duration.days" #js {:count days})
            "—"))

       ($ TableCell
          (:compactId contract))

       ($ TableCell
          (t (str "contracts.state." (lower-case state))))

       ($ TableCell
          ($ :div {:class-name "flex justify-end"}
             ($ ButtonGroup
                (if (= state "OPEN")
                  ($ Button {:variant "outline"
                             :data-test-id "take-back"
                             :onClick not-available}
                     (t "contracts.actions.take-back"))
                  ($ Button {:variant "outline" :asChild true}
                     (contract-link (t "contracts.actions.contract"))))
                ($ DropdownMenu
                   ($ DropdownMenuTrigger {:asChild true}
                      ($ Button {:variant "outline"
                                 :size "icon"
                                 :aria-label (t "common.more-actions")
                                 :title (t "common.more-actions")
                                 :data-test-id "contract-actions-menu"}
                         ($ ChevronDown)))
                   ($ DropdownMenuContent {:align "end" :class-name "min-w-48"}
                      (when (= state "OPEN")
                        ($ DropdownMenuItem {:asChild true}
                           (contract-link (t "contracts.actions.contract"))))
                      ($ DropdownMenuItem {:onSelect not-available}
                         (t "contracts.actions.value-list"))
                      ($ DropdownMenuItem {:onSelect not-available}
                         (t "contracts.actions.picking-list"))))))))))
