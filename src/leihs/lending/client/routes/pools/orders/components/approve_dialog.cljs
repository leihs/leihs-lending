(ns leihs.lending.client.routes.pools.orders.components.approve-dialog
  (:require
   ["@@/alert" :refer [Alert AlertDescription]]
   ["@@/customized/button" :refer [Button]]
   ["@@/dialog" :refer [Dialog DialogClose DialogContent DialogDescription
                        DialogFooter DialogHeader DialogTitle]]
   ["@@/label" :refer [Label]]
   ["@@/textarea" :refer [Textarea]]
   ["lucide-react" :refer [TriangleAlert]]
   ["react-i18next" :refer [useTranslation]]
   ["react-router" :as router]
   ["sonner" :refer [toast]]
   [clojure.string :refer [trim]]
   [leihs.lending.client.components.entities.items-list :refer [ItemsList]]
   [leihs.lending.client.lib.back-link :refer [use-back-state]]
   [leihs.lending.client.lib.roles :refer [use-group-manager?]]
   [leihs.lending.client.lib.urql :as urql]
   [leihs.lending.client.lib.utils :refer [jc]]
   [leihs.lending.client.provider.action-error-provider :refer [use-show-error]]
   [leihs.lending.client.routes.pools.orders.data :as data]
   [promesa.core :as p]
   [uix.core :as uix :refer [$ defui]]))

(defui ApproveDialog
  "Approves the order, showing what blocks it. Opens once its data is loaded;
   `on-loading-change` is called with whether it is still loading."
  [{:keys [order open? set-open! failed? edit-url on-success on-loading-change]}]
  (let [[t] (useTranslation)
        show-error! (use-show-error)
        {:keys [pool-id]} (jc (router/useParams))
        revalidator (router/useRevalidator)
        back-state (use-back-state)
        user (:user order)
        name (str (:firstname user) " " (:lastname user))
        [comment set-comment!] (uix/use-state "")
        [approving? set-approving!] (uix/use-state false)
        [refused? set-refused!] (uix/use-state false)
        [loaded? set-loaded!] (uix/use-state false)
        after-failure? (boolean (or failed? refused?))
        {{:keys [blockers items]} :data
         ready? :ready?
         error? :error?
         fetching? :fetching?
         refetch! :refetch!} (data/use-approval (:id order) open?)
        loading? (and open? (not loaded?))
        checking? (or (not ready?) fetching?)
        unforceable (some #(when (contains? blockers %) %) ["NOT_SUBMITTED" "EXPIRED"])
        force? (and ready? (boolean (seq blockers)))
        may-force? (not (use-group-manager?))
        submittable? (not (or error?
                              unforceable
                              (and force? (not may-force?))))
        close! (fn [open?]
                 (set-open! open?)
                 (when-not open?
                   (set-comment! "")
                   (set-refused! false)))
        approve! (fn []
                   (set-approving! true)
                   (-> (data/approve-order! pool-id (:id order)
                                            (when force? blockers)
                                            (not-empty (trim comment)))
                       (p/then (fn [_]
                                 (close! false)
                                 (.. toast (success (t "orders.approve-success")))
                                 (if on-success
                                   (on-success)
                                   (.revalidate revalidator))))
                       (p/catch (fn [error]
                                  (if (= 422 (urql/error-status error))
                                    (do (set-refused! true)
                                        (refetch!))
                                    (show-error! error))))
                       (p/finally (fn [_ _] (set-approving! false)))))]

    (uix/use-effect
     (fn []
       (cond
         (not open?) (set-loaded! false)
         (and ready? (not fetching?)) (set-loaded! true)))
     [open? ready? fetching?])

    (uix/use-effect
     (fn [] (when on-loading-change (on-loading-change loading?)))
     [on-loading-change loading?])

    ($ Dialog {:open (and open? loaded?) :on-open-change close!}
       ($ DialogContent {:class-name "sm:max-w-[780px]"
                         :data-test-id "approve-order-dialog"}

          ($ DialogHeader
             ($ DialogTitle (t "orders.approve-dialog.title"))
             ($ DialogDescription name))

          ($ :div {:class-name "grid gap-4"}

             (when (and (not error?) force?)
               ($ Alert {:variant "destructive"
                         :data-test-id "approve-order-blockers"}
                  ($ TriangleAlert)
                  ($ AlertDescription
                     (cond
                       unforceable
                       ($ :p (t (str "orders.approve-blockers." unforceable)))

                       :else
                       ($ :<>
                          ($ :p (if may-force?
                                  (t "orders.approve-blockers.confirm-force")
                                  (t "orders.approve-blockers.not-approvable")))
                          ($ :ul {:class-name "list-disc pl-5"}
                             (for [blocker ["SUSPENDED_USER" "SUSPENDED_DELEGATED_USER" "POOL_CLOSED" "UNAVAILABLE"]
                                   :when (contains? blockers blocker)]
                               ($ :li {:key blocker}
                                  (t (str "orders.approve-blockers." blocker))))))))))

             ($ :div
                ($ :div {:class-name "font-semibold text-sm mb-2"}
                   (t "components.entities.items.title"))
                (if error?
                  ($ :div {:class-name "text-sm text-error"}
                     (t "common.load-error"))
                  ($ ItemsList {:items items})))

             (when submittable?
               ($ :div {:class-name "grid gap-2"}
                  ($ Label {:html-for "approve-comment"}
                     (t "orders.approve-failed-dialog.comment"))
                  ($ Textarea {:id "approve-comment"
                               :class-name "min-h-24"
                               :data-test-id "approve-order-comment"
                               :value comment
                               :on-change #(set-comment! (.. % -target -value))}))))

          ($ DialogFooter
             ($ DialogClose {:as-child true}
                ($ Button {:type "button" :variant "outline"}
                   (t "common.cancel")))
             (when (and after-failure? edit-url)
               ($ Button {:variant "outline"
                          :asChild true}
                  ($ router/Link {:to edit-url
                                  :state back-state
                                  :data-test-id "approve-order-edit"}
                     (t "orders.approve-failed-dialog.edit-order"))))
             (when submittable?
               ($ Button {:type "button"
                          :variant "success"
                          :disabled (or approving? checking?)
                          :data-test-id "approve-order-submit"
                          :onClick approve!}
                  (if force?
                    (t "orders.approve-failed-dialog.force-approve")
                    (t "orders.approve-dialog.approve")))))))))
