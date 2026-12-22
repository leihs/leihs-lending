(ns leihs.lending.client.routes.pools.models.timeline.data
  (:require
   ["date-fns" :as date-fns]
   [leihs.lending.client.lib.date-utils :refer [date-from-iso]]
   [leihs.lending.client.lib.urql :as urql]
   [promesa.core :as p]))

(def timeline-query
  "query ($id: UUID!) {
     today
     model(id: $id) {
       id
       name
       borrowableQuantity
       availabilityChanges {
         date
         groups {
           entitlementGroup {
             id
             name
           }
           inQuantity
           foreignReservationIds
           reservations {
             id
             startDate
             endDate
             quantity
             status
             returnedDate
             item {
               id
               inventoryCode
             }
             user {
               id
               firstname
               lastname
               email
               phone
             }
           }
         }
       }
     }
   }")

(defn loader
  "Loader for /lending/:pool-id/models/:model-id/timeline — the model with its
   availability changes, and today's date."
  [pool-id model-id]
  (let [client (urql/make-pool-client pool-id)]
    (p/let [data (urql/run-query client timeline-query {:id model-id})]
      (if (:model data)
        data
        (throw (js/Response. nil #js {:status 404 :statusText "Model not found"}))))))

(defn- without-layout [^js url]
  (let [params (js/URLSearchParams. (.-search url))]
    (.delete params "layout")
    (str (.-pathname url) "?" params)))

(defn should-revalidate
  "No reload when only the `layout` search param changes."
  [^js args]
  (if (and (not= (.. args -currentUrl -search) (.. args -nextUrl -search))
           (= (without-layout (.-currentUrl args)) (without-layout (.-nextUrl args))))
    false
    (.-defaultShouldRevalidate args)))

(def ^:private min-months-after-today
  "How far ahead the timeline goes at least."
  3)

(def ^:private max-months-after-today
  "How far ahead the timeline goes at most."
  12)

(def ^:private months-after-last-end
  "Margin after the latest end date."
  1)

(defn group-key [group]
  (or (get-in group [:entitlementGroup :id]) "general"))

(defn change-at
  "The change holding on the day (\"yyyy-MM-dd\"), nil before the first one."
  [changes day]
  (last (take-while #(<= (compare (:date %) day) 0) changes)))

(defn groups-of
  "Distinct groups over all changes, in the order they come, the general group
   last."
  [changes]
  (->> changes
       (mapcat :groups)
       (reduce (fn [acc group]
                 (if (some #(= (group-key %) (group-key group)) acc)
                   acc
                   (conj acc group)))
               [])
       (sort-by #(= "general" (group-key %)))))

(defn- release-dates
  "Reservation id -> date of the first change after the last one holding it,
   i.e. from when it no longer counts. Absent when it counts to the end."
  [changes]
  (let [ids-of (fn [change]
                 (set (for [group (:groups change)
                            reservation (:reservations group)]
                        (:id reservation))))]
    (reduce (fn [acc [change next-change]]
              (let [next-ids (ids-of next-change)]
                (reduce #(cond-> %1 (not (next-ids %2)) (assoc %2 (:date next-change)))
                        acc
                        (ids-of change))))
            {}
            (partition 2 1 changes))))

(defn quota
  "The group's entitled quantity (general group: borrowable items minus all
   entitlements): its quantity left plus the reservations allocated to it."
  [group]
  (apply + (:inQuantity group) (map :quantity (:reservations group))))

(defn- bar-order
  "Sort key: start and end date, the user's first and last name, ids for
   namesakes."
  [{:keys [startDate endDate user id]}]
  [startDate endDate (:firstname user) (:lastname user) (:id user) id])

(defn reservations-by-group
  "Group key -> its reservations over all changes, each reservation under the
   first group holding it, sorted by `bar-order`. Each gets its `:releaseDate`
   (see `release-dates`) and `:foreign` when its user is not a member of the
   group."
  [changes]
  (let [releases (release-dates changes)
        entries (for [change changes
                      group (:groups change)
                      :let [foreign-ids (set (:foreignReservationIds group))]
                      reservation (:reservations group)]
                  [(group-key group)
                   (assoc reservation
                          :releaseDate (get releases (:id reservation))
                          :foreign (contains? foreign-ids (:id reservation)))])]
    (->> entries
         (reduce (fn [{:keys [seen] :as acc} [k reservation]]
                   (if (seen (:id reservation))
                     acc
                     (-> acc
                         (update :seen conj (:id reservation))
                         (update-in [:by-group k] (fnil conj []) reservation))))
                 {:seen #{} :by-group {}})
         :by-group
         (reduce-kv (fn [acc k reservations]
                      (assoc acc k (sort-by bar-order reservations)))
                    {}))))

(defn late? [reservation today-key]
  (and (= "SIGNED" (:status reservation))
       (neg? (compare (:endDate reservation) today-key))))

(defn range-end
  "Last day shown: `months-after-last-end` after the latest end date of the
   reservations not late, within `min-months-after-today` and
   `max-months-after-today`."
  [today-date reservations today-key]
  (let [lower (date-fns/addMonths today-date min-months-after-today)
        upper (date-fns/addMonths today-date max-months-after-today)
        wanted (some->> reservations
                        (remove #(late? % today-key))
                        (map :endDate)
                        sort
                        last
                        date-from-iso
                        (#(date-fns/addMonths % months-after-last-end)))]
    (if wanted
      (date-fns/min #js [(date-fns/max #js [wanted lower]) upper])
      lower)))

(defn user-name [{:keys [firstname lastname]}]
  (str firstname (when lastname (str " " lastname))))
