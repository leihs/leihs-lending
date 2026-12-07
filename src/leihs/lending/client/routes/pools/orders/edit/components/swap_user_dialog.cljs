(ns leihs.lending.client.routes.pools.orders.edit.components.swap-user-dialog
  (:require
   ["@@/combobox" :refer [Combobox ComboboxContent ComboboxEmpty ComboboxInput
                          ComboboxItem ComboboxList]]
   ["@@/customized/button" :refer [Button]]
   ["@@/dialog" :refer [Dialog DialogClose DialogContent DialogFooter
                        DialogHeader DialogTitle]]
   ["@@/input-group" :refer [InputGroupAddon]]
   ["@@/label" :refer [Label]]
   ["@@/select" :refer [Select SelectContent SelectItem SelectTrigger
                        SelectValue]]
   ["lucide-react" :refer [Search UserX Users]]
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

(defui UserItem
  [{:keys [user]}]
  (let [[t] (useTranslation)]
    ($ ComboboxItem {:value user
                     :class-name "justify-between gap-4 pr-2"
                     :data-test-id "user-search-item"}
       ($ :span {:class-name "flex items-center gap-2"}
          (when (:delegatorUser user)
            ($ Users {:class-name "size-4 text-muted-foreground"
                      :aria-label (t "orders.swap-user-dialog.delegation")}))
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

(defui SwapUserDialog
  "Hands the order over to another user, and for a delegation to one of its
   members."
  [{:keys [order open? set-open!]}]
  (let [[t] (useTranslation)
        show-error! (use-show-error)
        {:keys [pool-id]} (jc (router/useParams))
        revalidator (router/useRevalidator)
        [user set-user!] (uix/use-state nil)
        [delegated-user-id set-delegated-user-id!] (uix/use-state nil)
        [saving? set-saving!] (uix/use-state false)
        delegation? (some? (:delegatorUser user))
        members (when delegation? (data/delegation-members user))
        select-user! (fn [user]
                       (set-user! user)
                       (set-delegated-user-id! (some-> (data/delegation-members user)
                                                       first :id)))
        same-user? (= (:id user) (get-in order [:user :id]))
        valid? (and user
                    (not same-user?)
                    (or (not delegation?) delegated-user-id))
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
         (set-user! nil)
         (set-delegated-user-id! nil)))
     [open?])

    ($ Dialog {:open open? :on-open-change set-open!}
       ($ DialogContent {:class-name "sm:max-w-[640px]"
                         :data-test-id "swap-order-user-dialog"}
          ($ :div {:class-name "grid gap-4"}

             ($ DialogHeader
                ($ DialogTitle (t "orders.edit.swap-user")))

             ($ :div {:class-name "grid gap-2"}
                ($ Label (t "orders.swap-user-dialog.current-user"))
                ($ :span (full-name (:user order))))

             ($ :div {:class-name "grid gap-2"}
                ($ Label (t "orders.swap-user-dialog.new-user"))
                (when user
                  ($ :span {:class-name "flex items-center gap-2"
                            :data-test-id "swap-user-selected"}
                     (when delegation? ($ Users {:class-name "size-4 text-muted-foreground"}))
                     ($ :span {:class-name "font-medium"} (full-name user))
                     (when (:isSuspended user)
                       ($ UserX {:class-name "size-4 text-error"}))))
                (when same-user?
                  ($ :span {:class-name "text-sm text-error"}
                     (t "orders.swap-user-dialog.same-user")))
                ($ UserSearchField {:on-select select-user!}))

             (when delegation?
               ($ :div {:class-name "grid gap-2"}
                  ($ Label (t "orders.swap-user-dialog.delegated-user"))
                  ($ Select {:value (or delegated-user-id "")
                             :onValueChange set-delegated-user-id!}
                     ($ SelectTrigger {:class-name "w-full"
                                       :data-test-id "swap-user-delegated-user"}
                        ($ SelectValue {:placeholder (t "orders.swap-user-dialog.delegated-user-placeholder")}))
                     ($ SelectContent
                        (for [member members]
                          ($ SelectItem {:key (:id member) :value (:id member)}
                             (full-name member)))))))

             ($ DialogFooter
                ($ DialogClose {:as-child true}
                   ($ Button {:type "button" :variant "outline"}
                      (t "common.cancel")))
                ($ Button {:type "button"
                           :on-click save!
                           :disabled (or saving? (not valid?))
                           :data-test-id "swap-order-user-submit"}
                   (t "common.save"))))))))
