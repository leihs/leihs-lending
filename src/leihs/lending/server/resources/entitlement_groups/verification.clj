(ns leihs.lending.server.resources.entitlement-groups.verification
  "Verification levels of orders, contracts and visits. Each record falls into
  exactly one: NONE_REQUIRED (user in no verification-required group of the
  pool), USER (user in such a group, but no reserved model entitled through
  it) or USER_AND_MODEL (user in such a group and some reserved model entitled
  through it, i.e. to be verified)."
  (:require
   [honey.sql.helpers :as sql]))

(def VERIFIABLE-LEVELS [:USER :USER_AND_MODEL])

(defn user-cond
  "Whether `user-id` is in the set of users in a verification-required group of
  the pool. For filtering lists."
  [pool-id user-id]
  [:in user-id
   (-> (sql/select :egu.user_id)
       (sql/from [:entitlement_groups_users :egu])
       (sql/join [:entitlement_groups :eg] [:= :eg.id :egu.entitlement_group_id])
       (sql/where [:= :eg.inventory_pool_id pool-id]
                  [:= :eg.is_verification_required true]
                  [:!= :egu.user_id nil]))])

(defn user-and-model-expr
  "Whether a reservation matching `reservation-cond` (on alias `r`) is of a model
  its user is entitled to through a verification-required group of its pool.
  For selecting as a column."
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

(defn user-and-model-cond
  "Like `user-and-model-expr`, but as membership of `id` in the pool's set of
  matching `reservation-fk` values. For filtering lists."
  [pool-id id reservation-fk]
  [:in id
   (-> (sql/select reservation-fk)
       (sql/from [:reservations :r])
       (sql/join [:entitlements :e] [:= :e.model_id :r.model_id]
                 [:entitlement_groups :eg] [:= :eg.id :e.entitlement_group_id]
                 [:entitlement_groups_users :egu] [:and
                                                   [:= :egu.entitlement_group_id :eg.id]
                                                   [:= :egu.user_id :r.user_id]])
       (sql/where [:= :r.inventory_pool_id pool-id]
                  [:= :eg.inventory_pool_id pool-id]
                  [:= :eg.is_verification_required true]
                  [:!= reservation-fk nil]))])

(defn levels-cond
  "Condition matching records in any of `levels`, given the record's
  `user-cond` and `user-and-model-cond`."
  [levels user-cond user-and-model-cond]
  (->> (distinct levels)
       (map {:NONE_REQUIRED [:not user-cond]
             :USER [:and user-cond [:not user-and-model-cond]]
             :USER_AND_MODEL user-and-model-cond})
       (into [:or])))

(defn where-levels
  "Restricts `sqlmap` to `levels` unless empty. Pure group managers are always
  restricted to the verifiable levels."
  [sqlmap levels lending-manager? user-cond user-and-model-cond]
  (cond-> sqlmap
    (seq levels)
    (sql/where (levels-cond levels user-cond user-and-model-cond))

    (not lending-manager?)
    (sql/where (levels-cond VERIFIABLE-LEVELS user-cond user-and-model-cond))))
