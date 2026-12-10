(ns leihs.lending.client.routes.pools.orders.edit.components.swap-user-dialog
  (:require
   ["@@/combobox" :refer [Combobox ComboboxContent ComboboxEmpty ComboboxInput
                          ComboboxItem ComboboxList]]
   ["@@/customized/button" :refer [Button]]
   ["@@/dialog" :refer [Dialog DialogClose DialogContent DialogDescription
                        DialogFooter DialogHeader DialogTitle]]
   ["@@/input-group" :refer [InputGroupAddon]]
   ["@@/label" :refer [Label]]
   ["@@/select" :refer [Select SelectContent SelectItem SelectTrigger
                        SelectValue]]
   ["lucide-react" :refer [Search User UserX Users]]
   ["react-i18next" :refer [useTranslation]]
   ["react-router" :as router]
   [clojure.string :as str]
   [leihs.lending.client.lib.hooks :as hooks]
   [leihs.lending.client.lib.utils :refer [jc]]
   [leihs.lending.client.provider.action-error-provider :refer [use-show-error]]
   [leihs.lending.client.routes.pools.orders.edit.data :as data]
   [promesa.core :as p]
   [uix.core :as uix :refer [$ defui]]))

(defn- full-name [user]
  (str (:firstname user) " " (:lastname user)))

(defui ^:private UserIcon
  "Icon telling a delegation from a plain user."
  [{:keys [user]}]
  (let [[t] (useTranslation)
        delegation? (some? (:delegatorUser user))]
    ($ (if delegation? Users User)
       {:class-name "size-4 shrink-0 text-muted-foreground"
        :aria-label (t (if delegation?
                         "orders.swap-user-dialog.delegation"
                         "orders.swap-user-dialog.user"))})))

(defui UserItem
  [{:keys [user]}]
  (let [[t] (useTranslation)]
    ($ ComboboxItem {:value user
                     :class-name "justify-between gap-4 pr-2"
                     :data-test-id "user-search-item"}
       ($ :span {:class-name "flex items-center gap-2"}
          ($ UserIcon {:user user})
          ($ :span {:class-name "font-medium"} (full-name user))
          (when (:email user)
            ($ :span {:class-name "text-xs text-muted-foreground"} (:email user))))
       (when (:isSuspended user)
         ($ UserX {:class-name "size-4 text-error"
                   :aria-label (t "components.entities.user-popover.suspended")})))))

(defui UserSearchField
  "Search field offering the pool's users as you type."
  [{:keys [on-select]}]
  (let [[t] (useTranslation)
        [term set-term!] (uix/use-state "")
        [open? set-open!] (uix/use-state false)
        [debounced-term] (hooks/use-debounce (str/trim term) 300)
        search? (not (str/blank? debounced-term))
        {:keys [data ready? fetching?]} (data/use-user-search debounced-term search?)
        searching? (or (not= (str/trim term) debounced-term) (not ready?) fetching?)
        items (uix/use-memo #(into-array (if searching? [] (or data [])))
                            [data searching?])]
    ($ Combobox {:items items
                 :filter nil
                 :value nil
                 :open (and open? (not (str/blank? term)))
                 :onOpenChange set-open!
                 :inputValue term
                 :onInputValueChange (fn [value ^js details]
                                       (when-not (= (.-reason details) "item-press")
                                         (set-term! value)))
                 :itemToStringLabel full-name
                 :onValueChange (fn [user]
                                  (when user
                                    (set-term! "")
                                    (on-select user)))
                 :autoHighlight true}
       ($ ComboboxInput {:class-name "w-full"
                         :showTrigger false
                         :placeholder (t "orders.swap-user-dialog.search-placeholder")
                         :data-test-id "user-search-term"}
          ($ InputGroupAddon ($ Search)))
       ($ ComboboxContent {:class-name "pointer-events-auto"}
          ($ ComboboxEmpty
             (if searching?
               (t "orders.edit.search.searching")
               (t "orders.edit.search.no-results")))
          ($ ComboboxList {:data-test-id "user-search-results"}
             (fn [user]
               ($ UserItem {:key (:id user) :user user})))))))

(defui ^:private DelegatedUserSelect
  "Picks the delegation member the order is for."
  [{:keys [members ready? value on-change]}]
  (let [[t] (useTranslation)]
    ($ :div {:class-name "grid gap-2"}
       ($ Label (t "orders.swap-user-dialog.delegated-user"))
       (if (and ready? (empty? members))
         ($ :span {:class-name "text-sm text-error"
                   :data-test-id "swap-user-no-members"}
            (t "orders.swap-user-dialog.no-members"))
         ($ Select {:value (or value "")
                    :disabled (not ready?)
                    :onValueChange on-change}
            ($ SelectTrigger {:class-name "w-full"
                              :data-test-id "swap-user-delegated-user"}
               ($ SelectValue {:placeholder (t "orders.swap-user-dialog.delegated-user-placeholder")}))
            ($ SelectContent
               (for [member members]
                 ($ SelectItem {:key (:id member) :value (:id member)}
                    (full-name member)))))))))

(defui SwapUserDialog
  "Hands the order over to another user, and for a delegation to one of its
   members. An order of a delegation starts with the delegation selected, so
   just its member can be changed."
  [{:keys [order open? set-open!]}]
  (let [[t] (useTranslation)
        show-error! (use-show-error)
        {:keys [pool-id]} (jc (router/useParams))
        revalidator (router/useRevalidator)
        current-user-id (get-in order [:user :id])
        current-delegated-user-id (get-in order [:delegatedUser :id])
        [user set-user!] (uix/use-state nil)
        [chosen-member-id set-chosen-member-id!] (uix/use-state nil)
        [saving? set-saving!] (uix/use-state false)
        delegation? (some? (:delegatorUser user))
        same-user? (= (:id user) current-user-id)
        members-result (data/use-delegation-members (:id user) delegation?)
        members-ready? (and (:ready? members-result) (not (:fetching? members-result)))
        members (when members-ready? (:data members-result))
        delegated-user-id (or chosen-member-id
                              (when (and same-user?
                                         (some #(= (:id %) current-delegated-user-id) members))
                                current-delegated-user-id)
                              (when (= 1 (count members)) (:id (first members))))
        unchanged? (and same-user?
                        (or (not delegation?)
                            (= delegated-user-id current-delegated-user-id)))
        valid? (and user
                    (not unchanged?)
                    (or (not delegation?) delegated-user-id))
        select-user! (fn [user]
                       (set-user! user)
                       (set-chosen-member-id! nil))
        save! (fn []
                (set-saving! true)
                (-> (data/swap-user! pool-id (:id order) (:id user)
                                     (when delegation? delegated-user-id))
                    (p/then (fn [_]
                              (set-open! false)
                              (.revalidate revalidator)))
                    (p/catch show-error!)
                    (p/finally (fn [_ _] (set-saving! false)))))]

    (uix/use-effect
     (fn []
       (when open?
         (set-user! (when (get-in order [:user :delegatorUser]) (:user order)))
         (set-chosen-member-id! nil)))
     [open? order])

    ($ Dialog {:open open? :on-open-change set-open!}
       ($ DialogContent {:class-name "sm:max-w-[640px]"
                         :data-test-id "swap-order-user-dialog"}
          ($ :div {:class-name "grid gap-4"}

             ($ DialogHeader
                ($ DialogTitle (t "orders.edit.swap-user"))
                ($ DialogDescription {:class-name "sr-only"}
                   (t "orders.swap-user-dialog.description")))

             ($ :div {:class-name "grid gap-2"}
                ($ Label (t "orders.swap-user-dialog.current-user"))
                ($ :span {:data-test-id "swap-user-current"}
                   (full-name (:user order))
                   (when-let [delegated-user (:delegatedUser order)]
                     (str " (" (full-name delegated-user) ")"))))

             ($ :div {:class-name "grid gap-2"}
                ($ Label (t "orders.swap-user-dialog.new-user"))
                (when user
                  ($ :span {:class-name "flex items-center gap-2"
                            :data-test-id "swap-user-selected"}
                     ($ UserIcon {:user user})
                     ($ :span {:class-name "font-medium"} (full-name user))
                     (when (:isSuspended user)
                       ($ UserX {:class-name "size-4 text-error"}))))
                (when (and same-user? (not delegation?))
                  ($ :span {:class-name "text-sm text-error"}
                     (t "orders.swap-user-dialog.same-user")))
                ($ UserSearchField {:on-select select-user!}))

             (when delegation?
               ($ DelegatedUserSelect {:members members
                                       :ready? members-ready?
                                       :value delegated-user-id
                                       :on-change set-chosen-member-id!}))

             ($ DialogFooter
                ($ DialogClose {:as-child true}
                   ($ Button {:type "button" :variant "outline"}
                      (t "common.cancel")))
                ($ Button {:type "button"
                           :on-click save!
                           :disabled (or saving? (not valid?))
                           :data-test-id "swap-order-user-submit"}
                   (t "common.save"))))))))
