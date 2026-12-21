(ns leihs.lending.server.resources.entitlement-groups.verification
  "Verification levels of orders, contracts and visits. Each record falls into
  exactly one: NONE_REQUIRED (user in no verification-required group of the
  pool), USER (user in such a group, but no reserved model entitled through
  it) or USER_AND_MODEL (user in such a group and some reserved model entitled
  through it, i.e. to be verified)."
  (:require
   [honey.sql.helpers :as sql]))

(def VERIFIABLE-LEVELS [:USER :USER_AND_MODEL])

(defn user-expr
  "Whether the user is in a verification-required group of the pool."
  [user-id pool-id]
  [:exists
   (-> (sql/select 1)
       (sql/from [:entitlement_groups_users :egu])
       (sql/join [:entitlement_groups :eg] [:= :eg.id :egu.entitlement_group_id])
       (sql/where [:= :egu.user_id user-id]
                  [:= :eg.inventory_pool_id pool-id]
                  [:= :eg.is_verification_required true]))])

(defn user-and-model-expr
  "Whether a reservation matching `reservation-cond` (on alias `r`) is of a model
  its user is entitled to through a verification-required group of its pool."
  [reservation-cond]
  [:exists
   (-> (sql/select 1)
       (sql/from [:reservations :r])
       (sql/join [:entitlements :e] [:= :e.model_id :r.model_id]
                 [:entitlement_groups :eg] [:= :eg.id :e.entitlement_group_id]
                 [:entitlement_groups_users :egu] [:= :egu.entitlement_group_id :eg.id])
       (sql/where reservation-cond
                  [:= :egu.user_id :r.user_id]
                  [:= :eg.inventory_pool_id :r.inventory_pool_id]
                  [:= :eg.is_verification_required true]))])

(defn levels-cond
  "Condition matching records in any of `levels`, given the record's
  `user-expr` and `user-and-model-expr`."
  [levels user-expr user-and-model-expr]
  (->> (distinct levels)
       (map {:NONE_REQUIRED [:not user-expr]
             :USER [:and user-expr [:not user-and-model-expr]]
             :USER_AND_MODEL user-and-model-expr})
       (into [:or])))

(defn where-levels
  "Restricts `sqlmap` to `levels` unless empty. Pure group managers are always
  restricted to the verifiable levels."
  [sqlmap levels lending-manager? user-expr user-and-model-expr]
  (cond-> sqlmap
    (seq levels)
    (sql/where (levels-cond levels user-expr user-and-model-expr))

    (not lending-manager?)
    (sql/where (levels-cond VERIFIABLE-LEVELS user-expr user-and-model-expr))))
