(ns leihs.lending.client.routes.pools.orders.edit.page
  (:require
   ["@@/alert" :refer [Alert AlertDescription]]
   ["@@/badge" :refer [Badge]]
   ["@@/button-group" :refer [ButtonGroup ButtonGroupSeparator]]
   ["@@/card" :refer [Card CardContent CardHeader]]
   ["@@/customized/button" :refer [Button]]
   ["@@/dropdown-menu" :refer [DropdownMenu DropdownMenuContent
                               DropdownMenuItem DropdownMenuTrigger]]
   ["lucide-react" :refer [ArrowRightLeft ChevronDown SquarePen TriangleAlert UserX]]
   ["react-i18next" :refer [useTranslation]]
   ["react-router" :as router]
   ["sonner" :refer [toast]]
   [clojure.string :refer [blank?]]
   [leihs.lending.client.components.entities.user-popover :refer [UserPopover]]
   [leihs.lending.client.lib.back-link :refer [use-back-url]]
   [leihs.lending.client.lib.post-form :as post-form]
   [leihs.lending.client.lib.urql :as urql]
   [leihs.lending.client.lib.utils :refer [cj jc]]
   [leihs.lending.client.provider.action-error-provider :refer [use-show-error]]
   [leihs.lending.client.routes.pools.orders.components.approve-dialog :refer [ApproveDialog]]
   [leihs.lending.client.routes.pools.orders.components.reject-dialog :refer [RejectDialog]]
   [leihs.lending.client.routes.pools.orders.data :as data]
   [leihs.lending.client.routes.pools.orders.edit.components.add-reservation-form :refer [AddReservationForm use-dates]]
   [leihs.lending.client.routes.pools.orders.edit.components.calendar-dialog :refer [CalendarDialog]]
   [leihs.lending.client.routes.pools.orders.edit.components.catalog-dialog :refer [CatalogDialog]]
   [leihs.lending.client.routes.pools.orders.edit.components.purpose-dialog :refer [PurposeDialog]]
   [leihs.lending.client.routes.pools.orders.edit.components.reservation-lines :refer [DeleteMenuItem ReservationLines line-key]]
   [leihs.lending.client.routes.pools.orders.edit.components.swap-user-dialog :refer [SwapUserDialog]]
   [leihs.lending.client.routes.pools.orders.edit.data :as edit-data]
   [promesa.core :as p]
   [uix.core :as uix :refer [$ defui]]))

(defn- previous-quantities
  "Line key to the quantity each line held before `added-ids` were added to
   it, for the lines that held any."
  [lines added-ids]
  (into {}
        (for [line lines
              :let [before (- (:quantity line)
                              (count (filter added-ids (:reservationIds line))))]
              :when (pos? before)]
          [(line-key line) before])))

(defui page []
  (let [[t] (useTranslation)
        show-error! (use-show-error)
        {:keys [pool-id]} (jc (router/useParams))
        navigate (router/useNavigate)
        {:keys [order]} (router/useLoaderData)
        user (:user order)
        name (str (:firstname user) " " (:lastname user))
        delegated-user (:delegatedUser order)
        purpose (:purpose order)
        submitted? (= (:state order) "SUBMITTED")
        back-url (use-back-url (str "/lending/" pool-id "/orders"))
        back! #(navigate back-url)

        [purpose-open? set-purpose-open!] (uix/use-state false)
        [swap-user-open? set-swap-user-open!] (uix/use-state false)
        [reject-open? set-reject-open!] (uix/use-state false)
        [approve-open? set-approve-open!] (uix/use-state false)
        [approve-failed? set-approve-failed!] (uix/use-state false)
        [approving? set-approving!] (uix/use-state false)
        [approve-loading? set-approve-loading!] (uix/use-state false)
        approve! (fn []
                   (set-approving! true)
                   (-> (data/approve-order! pool-id (:id order))
                       (p/then (fn [_]
                                 (.. toast (success (t "orders.approve-success")))
                                 (back!)))
                       (p/catch (fn [error]
                                  (if (= 422 (urql/error-status error))
                                    (do (set-approve-failed! true)
                                        (set-approve-open! true))
                                    (show-error! error))))
                       (p/finally (fn [_ _] (set-approving! false)))))
        approve-with-comment! (fn []
                                (set-approve-failed! false)
                                (set-approve-open! true))

        lines (:reservationLines order)
        add-dates (use-dates lines)
        [selected set-selected!] (uix/use-state #{})
        selected-lines (filterv #(contains? selected (line-key %)) lines)
        selected-ids #(mapcat :reservationIds selected-lines)
        toggle! (fn [line-key on?]
                  (set-selected! #((if on? conj disj) % line-key)))
        toggle-many! (fn [line-keys on?]
                       (set-selected! #(apply (if on? conj disj) % line-keys)))
        [calendar-lines set-calendar-lines!] (uix/use-state nil)
        open-calendar! (fn [lines] (set-calendar-lines! (vec lines)))
        revalidator (router/useRevalidator)
        [pending set-pending!] (uix/use-state nil)
        [post-add set-post-add!] (uix/use-state nil)
        [undoing? set-undoing!] (uix/use-state false)
        latest-lines (uix/use-ref lines)
        _ (reset! latest-lines lines)
        reload! (fn [select-ids added-ids]
                  (set-post-add! nil)
                  (set-pending! {:stale-lines @latest-lines
                                 :select-ids (set select-ids)
                                 :added-ids (set added-ids)})
                  (.revalidate revalidator))
        _ (uix/use-effect
           (fn []
             (when (and pending (not (identical? lines (:stale-lines pending))))
               (let [{:keys [select-ids added-ids]} pending
                     select-lines (filter #(some select-ids (:reservationIds %)) lines)
                     before (when (seq added-ids)
                              (previous-quantities select-lines added-ids))]
                 (set-pending! nil)
                 (set-selected! (set (map line-key select-lines)))
                 (when (seq before)
                   (let [increases (for [line select-lines
                                         :when (contains? before (line-key line))]
                                     (- (:quantity line) (get before (line-key line))))]
                     (set-post-add! {:added-ids added-ids
                                     :before before
                                     :increase (when (apply = increases) (first increases))}))))))
           [pending lines])
        undo-add! (fn []
                    (set-undoing! true)
                    (-> (edit-data/delete-reservations! pool-id (vec (:added-ids post-add)))
                        (p/then (fn [_]
                                  (.. toast (success (t "orders.edit.merged-into-existing.undone")))
                                  (reload! [] nil)))
                        (p/catch show-error!)
                        (p/finally (fn [_ _] (set-undoing! false)))))
        added! (fn [reservation-ids]
                 (if (seq reservation-ids)
                   (reload! reservation-ids reservation-ids)
                   (reload! (selected-ids) nil)))
        saved! (fn [new-ids]
                 (let [edited-ids (set (mapcat :reservationIds calendar-lines))
                       edited-selected? (some #(contains? selected (line-key %)) calendar-lines)]
                   (reload! (cond-> (remove edited-ids (selected-ids))
                              edited-selected? (concat new-ids))
                            nil)))
        [swap-model-line set-swap-model-line!] (uix/use-state nil)
        [swap-model-open? set-swap-model-open!] (uix/use-state false)
        open-swap-model! (fn [line]
                           (set-swap-model-line! line)
                           (set-swap-model-open! true))
        swap-model! (fn [model]
                      (p/let [_ (edit-data/swap-model! pool-id swap-model-line (:id model))]
                        (.. toast (success (t "orders.edit.model-swapped" (cj {:name (:name model)}))))
                        (reload! (selected-ids) nil)))
        print-selection! #(post-form/open-in-new-tab!
                           (str "/lending/" pool-id "/reservations/value-list")
                           (for [id (selected-ids)]
                             ["ids" id]))
        delete-lines! (fn [to-delete]
                        (-> (edit-data/delete-lines! pool-id to-delete)
                            (p/then (fn [_]
                                      (set-post-add! nil)
                                      (set-selected! #(apply disj % (map line-key to-delete)))
                                      (.revalidate revalidator)))
                            (p/catch show-error!)))]

    ($ Card
       ($ CardHeader

          (when-not submitted?
            ($ Alert {:variant "destructive"}
               ($ TriangleAlert)
               ($ AlertDescription
                  "Order is not in SUBMITTED state, this feature will not work. To be implemented")))

          ($ :div {:class-name "flex flex-wrap justify-between gap-4"}
             ($ :div
                ($ :div {:class-name "flex items-center gap-3"}
                   ($ :h1 {:class-name "text-2xl flex items-center gap-2"}
                      (t "orders.edit.title")
                      ($ UserPopover {:user user
                                      :name name
                                      :use-details data/use-user-details
                                      :test-id "order-user-popover-trigger"}
                         ($ :span {:class-name "font-bold"} name)
                         (when delegated-user
                           ($ :span {:data-test-id "order-delegated-user"}
                              (str "(" (:firstname delegated-user) " "
                                   (:lastname delegated-user) ")")))
                         (when (:isSuspended user)
                           ($ UserX {:class-name "size-5 text-error"}))))
                   ($ Button {:variant "outline"
                              :size "icon-sm"
                              :title (t "orders.edit.swap-user")
                              :aria-label (t "orders.edit.swap-user")
                              :data-test-id "swap-order-user"
                              :onClick #(set-swap-user-open! true)}
                      ($ ArrowRightLeft)))
                ($ :div {:class-name "flex items-start gap-3 mt-2"}
                   ($ :span {:class-name (str "mt-1 whitespace-pre-wrap"
                                              (when (blank? purpose) " text-muted-foreground"))}
                      (if (blank? purpose)
                        (t "orders.edit.purpose-placeholder")
                        purpose))
                   ($ Button {:variant "outline"
                              :size "icon-sm"
                              :title (t "orders.edit.edit-purpose")
                              :aria-label (t "orders.edit.edit-purpose")
                              :data-test-id "edit-order-purpose"
                              :onClick #(set-purpose-open! true)}
                      ($ SquarePen))))

             ($ :div {:class-name "flex items-start gap-2"}
                ($ Button {:variant "destructive"
                           :data-test-id "reject-order"
                           :onClick #(set-reject-open! true)}
                   (t "orders.edit.reject"))
                ($ ButtonGroup
                   ($ Button {:variant "success"
                              :loading (or approving? approve-loading?)
                              :data-test-id "approve-order"
                              :onClick approve!}
                      (t "orders.edit.approve"))
                   ($ ButtonGroupSeparator)
                   ($ DropdownMenu
                      ($ DropdownMenuTrigger {:asChild true}
                         ($ Button {:size "icon"
                                    :aria-label (t "common.more-actions")
                                    :title (t "common.more-actions")
                                    :variant "success"
                                    :data-test-id "approve-order-menu"}
                            ($ ChevronDown)))
                      ($ DropdownMenuContent {:align "end" :class-name "min-w-48"}
                         ($ DropdownMenuItem {:onSelect approve-with-comment!
                                              :data-test-id "approve-order-with-comment"}
                            (t "orders.edit.approve-with-comment")))))))

          ($ :hr {:class-name "border-border mt-3"}))

       ($ CardContent
          ($ :div {:class-name "grid gap-8"}
             ($ :div {:class-name "flex flex-wrap items-center justify-between gap-2"}

                ($ AddReservationForm {:order order
                                       :dates add-dates
                                       :on-added added!})

                ($ ButtonGroup
                   ($ Button {:disabled (empty? selected)
                              :data-test-id "edit-selection"
                              :onClick #(open-calendar! selected-lines)}
                      (t "orders.edit.edit-selection")
                      ($ Badge {:variant "secondary"} (count selected)))
                   ($ ButtonGroupSeparator)
                   ($ DropdownMenu
                      ($ DropdownMenuTrigger {:asChild true}
                         ($ Button {:size "icon"
                                    :aria-label (t "common.more-actions")
                                    :title (t "common.more-actions")
                                    :disabled (empty? selected)
                                    :data-test-id "selection-actions-menu"}
                            ($ ChevronDown)))
                      ($ DropdownMenuContent {:align "end" :class-name "min-w-48"}
                         ($ DropdownMenuItem {:onSelect print-selection!
                                              :data-test-id "print-selection"}
                            (t "orders.edit.print-selection"))
                         ($ DeleteMenuItem {:blocked? (= (count selected-lines) (count lines))
                                            :on-select #(delete-lines! selected-lines)
                                            :data-test-id "delete-selection"}
                            (t "orders.edit.delete-selection"))))))

             (when-let [{:keys [before increase]} post-add]
               ($ Alert {:class-name (str "items-center border-amber-300 bg-amber-50 text-amber-900 [&>svg]:translate-y-0"
                                          " dark:border-amber-800 dark:bg-amber-950 dark:text-amber-200")
                         :data-test-id "post-add"}
                  ($ TriangleAlert)
                  ($ :div {:class-name "col-start-2 flex flex-wrap items-center justify-between gap-2"}
                     ($ :span
                        (if increase
                          (t "orders.edit.merged-into-existing.text-increase"
                             (cj {:count (count before) :increase increase}))
                          (t "orders.edit.merged-into-existing.text"
                             (cj {:count (count before)}))))
                     ($ :div {:class-name "flex gap-2"}
                        ($ Button {:variant "outline"
                                   :loading undoing?
                                   :data-test-id "post-add-undo"
                                   :onClick undo-add!}
                           (t "orders.edit.merged-into-existing.undo"))
                        ($ Button {:disabled undoing?
                                   :data-test-id "post-add-keep"
                                   :onClick #(set-post-add! nil)}
                           (t "orders.edit.merged-into-existing.keep"))))))

             ($ ReservationLines {:lines lines
                                  :selected selected
                                  :merged (:before post-add)
                                  :toggle! toggle!
                                  :toggle-many! toggle-many!
                                  :applied-range (:range add-dates)
                                  :on-apply-range (:set-range! add-dates)
                                  :on-edit-line #(open-calendar! [%])
                                  :on-swap-model-line open-swap-model!
                                  :on-delete-line #(delete-lines! [%])
                                  :use-model-image edit-data/use-model-image})))

       ($ PurposeDialog {:order order
                         :open? purpose-open?
                         :set-open! set-purpose-open!})
       ($ SwapUserDialog {:order order
                          :open? swap-user-open?
                          :set-open! set-swap-user-open!})
       ($ RejectDialog {:order order
                        :open? reject-open?
                        :set-open! set-reject-open!
                        :use-items data/use-items
                        :on-success back!})
       ($ ApproveDialog {:order order
                         :open? approve-open?
                         :set-open! set-approve-open!
                         :failed? approve-failed?
                         :on-success back!
                         :on-loading-change set-approve-loading!})
       ($ CalendarDialog {:order order
                          :lines (or calendar-lines [])
                          :open? (boolean (seq calendar-lines))
                          :set-open! #(when-not % (set-calendar-lines! nil))
                          :on-saved saved!})
       ($ CatalogDialog {:title (t "orders.edit.line-swap-model")
                         :date-range {:start-date (:startDate swap-model-line)
                                      :end-date (:endDate swap-model-line)
                                      :user-id (:id user)}
                         :quantity (or (:quantity swap-model-line) 1)
                         :current-model-id (get-in swap-model-line [:model :id])
                         :open? swap-model-open?
                         :set-open! set-swap-model-open!
                         :on-select swap-model!}))))
