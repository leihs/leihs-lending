(ns leihs.lending.client.routes.pools.orders.edit.data
  (:require
   ["date-fns" :as date-fns]
   [leihs.lending.client.lib.calendar :as cal]
   [leihs.lending.client.lib.urql :as urql]
   [promesa.core :as p]
   [uix.core :as uix]))

(def order-query
  "query ($id: UUID!) {
     order(id: $id) {
       id
       purpose
       state
       user {
         id
         firstname
         lastname
         isSuspended
         delegatorUser {
           id
           firstname
           lastname
         }
       }
       delegatedUser {
         id
         firstname
         lastname
       }
       reservationLines {
         quantity
         availableQuantity
         totalAvailableQuantity
         startDate
         endDate
         reservationIds
         model {
           id
           name
           type
           isPackage
           thumbnailUrl
           borrowableQuantity
         }
       }
     }
   }")

(defn loader
  "Loader for /lending/:pool-id/orders/:order-id — the order with the lines the
   edit page lists."
  [pool-id order-id]
  (let [client (urql/make-pool-client pool-id)]
    (p/let [data (urql/run-query client order-query {:id order-id})]
      (if-let [order (:order data)]
        {:order order}
        (throw (js/Response. nil #js {:status 404 :statusText "Order not found"}))))))

(def model-image-query
  "query ($id: UUID!) {
     model(id: $id) {
       imageUrl
     }
   }")

(defn use-model-image
  "Loads the full-size image the model image dialog shows."
  [model-id enabled?]
  (-> (urql/use-lazy-query model-image-query {:id model-id} enabled?)
      (update :data #(-> % :model :imageUrl))))

(def model-availability-query
  "query ($modelId: UUID!, $startDate: Date!, $endDate: Date!, $userId: UUID,
          $excludeReservationIds: [UUID!]) {
     model(id: $modelId) {
       availability(startDate: $startDate, endDate: $endDate, userId: $userId,
                    excludeReservationIds: $excludeReservationIds) {
         date
         availableQuantity
         totalAvailableQuantity
         holidayName
         startDateRestrictions
         endDateRestrictions
       }
     }
   }")

(defn- calendar-months
  "The month shown, followed by the adjacent ones to load ahead, none before
   `min-month`."
  [month min-month]
  (remove #(and min-month (date-fns/isBefore % min-month))
          [month (date-fns/addMonths month 1) (date-fns/addMonths month -1)]))

(defn- use-calendar-days
  "Days of the booking calendar (`extract`ed from the `query` result) keyed by
   date. Loads the grid of one month per request, that of `month` along with
   the adjacent ones, and keeps them while `enabled?`, `pool-id` and `variables`
   stay the same. Days not loaded yet are missing from `:days`. Months that failed are
   requested again once `month` changes."
  [query extract {:keys [pool-id variables month min-month enabled?]}]
  (let [[cache set-cache!] (uix/use-state nil)
        context (pr-str [pool-id variables])
        months (when (= context (:context cache)) (:months cache))]

    (uix/use-effect
     (fn []
       (set-cache! (fn [c]
                     (if (some (comp :error? val) (:months c))
                       (update c :months #(into {} (remove (comp :error? val)) %))
                       c))))
     [month])

    (uix/use-effect
     (fn []
       (if-not enabled?
         (set-cache! nil)
         (let [missing (remove #(contains? months (cal/day-key %))
                               (calendar-months month min-month))
               fetch! (fn [month]
                        (let [k (cal/day-key month)
                              {:keys [start end]} (cal/grid-range month)
                              store! (fn [entry]
                                       (set-cache! #(cond-> %
                                                      (= context (:context %))
                                                      (assoc-in [:months k] entry))))]
                          (-> (urql/run-query (urql/make-pool-client pool-id) query
                                              (assoc variables
                                                     :startDate (cal/day-key start)
                                                     :endDate (cal/day-key end)))
                              (p/then #(store! {:days (extract %)}))
                              (p/catch #(store! {:error? true})))))]
           (when (seq missing)
             (set-cache! (fn [c]
                           (reduce #(assoc-in %1 [:months (cal/day-key %2)] {})
                                   (if (= context (:context c)) c {:context context})
                                   missing)))
             (run! fetch! missing)))))
     [enabled? pool-id query extract variables context month min-month months])

    (let [{:keys [days error?]} (get months (cal/day-key month))]
      {:days (cal/index-by-date (mapcat :days (vals months)))
       :loading? (and (nil? days) (not error?)
                      (not (and min-month (date-fns/isBefore month min-month))))
       :error? (boolean error?)})))

(defn- model-availability-days [data]
  (-> data :model :availability))

(defn use-model-availability
  "Booking calendar of a single model, as it looks once the reservations being
   edited are taken out of it. See `use-calendar-days`."
  [opts]
  (use-calendar-days model-availability-query model-availability-days opts))

(def reservations-availability-query
  "query ($reservationIds: [UUID!]!, $startDate: Date!, $endDate: Date!) {
     availability(reservationIds: $reservationIds, startDate: $startDate,
                  endDate: $endDate) {
       date
       available
       totalAvailable
       holidayName
       startDateRestrictions
       endDateRestrictions
     }
   }")

(defn use-reservations-availability
  "Booking calendar telling whether all the given reservations can be served,
   day by day. See `use-calendar-days`."
  [opts]
  (use-calendar-days reservations-availability-query :availability opts))

(defn- lines-availability-query
  "One aliased `model` field per variable name, each with its period
   availability. Selects `__typename` too, keeping the query valid without
   models."
  [model-var-names]
  (str "query ($startDate: Date!, $endDate: Date!, $userId: UUID!,"
       " $excludeReservationIds: [UUID!]"
       (apply str (map #(str ", $" % ": UUID!") model-var-names))
       ") {\n  __typename\n"
       (apply str (map #(str "  " % ": model(id: $" % ") {"
                             " periodAvailability(startDate: $startDate,"
                             " endDate: $endDate, userId: $userId,"
                             " excludeReservationIds: $excludeReservationIds)"
                             " { availableQuantity totalAvailableQuantity } }\n")
                       model-var-names))
       "}"))

(defn use-lines-availability
  "Model id -> availability (`:availableQuantity :totalAvailableQuantity`) of
   the given models over the date range for the user, with the reservations
   being edited taken out of it. Nil while (re)loading; `:error?` is only set
   once a request has failed and no other is in flight."
  [model-ids {:keys [start-date end-date user-id exclude-reservation-ids]} enabled?]
  (let [var-names (mapv #(str "m" %) (range (count model-ids)))
        {:keys [data fetching? error?] :as result}
        (urql/use-lazy-query (lines-availability-query var-names)
                             (merge {:startDate start-date
                                     :endDate end-date
                                     :userId user-id
                                     :excludeReservationIds exclude-reservation-ids}
                                    (zipmap (map keyword var-names) model-ids))
                             (and enabled? (seq model-ids)))]
    (assoc result
           :data (when (and data (not fetching?))
                   (zipmap model-ids
                           (map #(get-in data [(keyword %) :periodAvailability])
                                var-names)))
           :error? (and error? (not fetching?)))))

(defn- update-lines-mutation
  "One `createModelReservation` per entry of `model-vars` (the variable holding
   its model), followed by deleting the replaced reservations. Mutation fields
   run in order, so the order never runs out of reservations in between."
  [model-var-names model-vars]
  (str "mutation ($orderId: UUID!, $userId: UUID!, $startDate: Date!,"
       " $endDate: Date!, $ids: [UUID!]!"
       (apply str (map #(str ", $" % ": UUID!") model-var-names))
       ") {\n"
       (apply str (map-indexed
                   (fn [i model-var]
                     (str "  create" i ": createModelReservation(orderId: $orderId,"
                          " userId: $userId, modelId: $" model-var ","
                          " startDate: $startDate, endDate: $endDate) { id }\n"))
                   model-vars))
       "  deleteReservations(ids: $ids)\n}"))

(defn update-lines!
  "Replaces the reservations of the order's `lines` by ones over the new date
   range — `quantity` per line if given, else the line's own quantity. Runs as
   one request and thus one transaction. Resolves to the new reservation ids."
  [pool-id order lines {:keys [start-date end-date quantity]}]
  (let [model-of #(get-in % [:model :id])
        model-ids (vec (distinct (map model-of lines)))
        var-names (mapv #(str "modelId" %) (range (count model-ids)))
        var-of (zipmap model-ids var-names)
        model-vars (for [line lines
                         _ (range (or quantity (:quantity line)))]
                     (var-of (model-of line)))]
    (p/let [data (urql/run-mutation (urql/make-pool-client pool-id)
                                    (update-lines-mutation var-names model-vars)
                                    (merge {:orderId (:id order)
                                            :userId (get-in order [:user :id])
                                            :startDate start-date
                                            :endDate end-date
                                            :ids (vec (mapcat :reservationIds lines))}
                                           (zipmap (map keyword var-names) model-ids)))]
      (keep #(:id (val %)) data))))

(def swap-model-mutation
  "mutation ($ids: [UUID!]!, $modelId: UUID!) {
     swapModel(ids: $ids, modelId: $modelId) {
       id
     }
   }")

(defn swap-model!
  "Sets the model of the `line`'s reservations to `model-id`."
  [pool-id line model-id]
  (urql/run-mutation (urql/make-pool-client pool-id)
                     swap-model-mutation
                     {:ids (:reservationIds line)
                      :modelId model-id}))

(def model-search-query
  "query ($term: String!, $startDate: Date!, $endDate: Date!, $userId: UUID!,
          $withTemplates: Boolean!) {
     templates(term: $term) @include(if: $withTemplates) {
       items {
         id
         name
       }
     }
     models(term: $term) {
       items {
         id
         name
         type
         isPackage
         borrowableQuantity
         periodAvailability(startDate: $startDate, endDate: $endDate,
                            userId: $userId) {
           availableQuantity
           totalAvailableQuantity
         }
       }
     }
   }")

(defn use-model-search
  "Models and templates matching `term`, as groups `{:label :items}` for the
   search field of the add-reservation form. Models carry their availability
   over the date range for the user. Templates only `with-templates?`."
  [term {:keys [start-date end-date user-id]} with-templates? enabled?]
  (let [{:keys [data] :as result} (urql/use-lazy-query model-search-query
                                                       {:term term
                                                        :startDate start-date
                                                        :endDate end-date
                                                        :userId user-id
                                                        :withTemplates (boolean with-templates?)}
                                                       enabled?)]
    (assoc result :data
           (when data
             [{:label :models
               :items (mapv #(-> (dissoc % :periodAvailability)
                                 (merge (:periodAvailability %))
                                 (assoc :kind :model))
                            (get-in data [:models :items]))}
              {:label :templates
               :items (mapv #(assoc % :kind :template)
                            (get-in data [:templates :items]))}]))))

(def category-tree-query
  "Category tree nested 6 levels deep; deeper categories are cut off."
  "fragment CategoryFields on Category {
     id
     name
   }
   query {
     categories {
       ...CategoryFields
       children {
         ...CategoryFields
         children {
           ...CategoryFields
           children {
             ...CategoryFields
             children {
               ...CategoryFields
               children {
                 ...CategoryFields
               }
             }
           }
         }
       }
     }
   }")

(defn use-category-tree
  "The pool's category tree (`:id :name :children`), limited to categories
   with lendable models."
  []
  (-> (urql/use-lazy-query category-tree-query {} true)
      (update :data :categories)))

(def catalog-models-query
  "query ($term: String, $categoryId: UUID, $page: Int, $perPage: Int,
          $startDate: Date!, $endDate: Date!, $userId: UUID!,
          $availableFor: AvailableForInput) {
     models(term: $term, categoryId: $categoryId, page: $page,
            perPage: $perPage, availableFor: $availableFor) {
       totalCount
       hasNextPage
       items {
         id
         name
         type
         isPackage
         thumbnailUrl
         borrowableQuantity
         periodAvailability(startDate: $startDate, endDate: $endDate,
                            userId: $userId) {
           availableQuantity
           totalAvailableQuantity
         }
       }
     }
   }")

(def catalog-page-size 20)

(defn use-catalog-models
  "Page `page` (1-based, `catalog-page-size` models) of the `category` (with its
   descendants) matching `term`, with the models' availability over the date
   range for the user. With `available-quantity`, only models having that many
   items available.

   Returns `:data` as a map:
   - `:items`
   - `:has-next-page?`
   - `:total-count` nil with `available-quantity`"
  [term category page {:keys [start-date end-date user-id]} available-quantity enabled?]
  (-> (urql/use-lazy-query catalog-models-query
                           {:term term
                            :categoryId (:id category)
                            :page page
                            :perPage catalog-page-size
                            :startDate start-date
                            :endDate end-date
                            :userId user-id
                            :availableFor (when available-quantity
                                            {:startDate start-date
                                             :endDate end-date
                                             :userId user-id
                                             :quantity available-quantity})}
                           enabled?)
      (update :data (fn [{:keys [models]}]
                      (when models
                        {:items (mapv #(-> (dissoc % :periodAvailability)
                                           (merge (:periodAvailability %)))
                                      (:items models))
                         :has-next-page? (:hasNextPage models)
                         :total-count (:totalCount models)})))))

(def create-model-reservation-mutation
  "mutation ($orderId: UUID!, $userId: UUID!, $modelId: UUID!,
             $startDate: Date!, $endDate: Date!) {
     createModelReservation(orderId: $orderId, userId: $userId,
                            modelId: $modelId, startDate: $startDate,
                            endDate: $endDate) {
       id
     }
   }")

(defn create-model-reservation!
  "Adds one reservation of the model to the order, for the order's user."
  [pool-id order model-id {:keys [start-date end-date]}]
  (urql/run-mutation (urql/make-pool-client pool-id)
                     create-model-reservation-mutation
                     {:orderId (:id order)
                      :userId (get-in order [:user :id])
                      :modelId model-id
                      :startDate start-date
                      :endDate end-date}))

(def create-template-reservations-mutation
  "mutation ($orderId: UUID!, $userId: UUID!, $templateId: UUID!,
             $startDate: Date!, $endDate: Date!) {
     createTemplateReservations(orderId: $orderId, userId: $userId,
                                templateId: $templateId,
                                startDate: $startDate, endDate: $endDate) {
       id
     }
   }")

(defn create-template-reservations!
  "Adds one reservation per unit of each of the template's models lendable in
   the pool to the order, for the order's user."
  [pool-id order template-id {:keys [start-date end-date]}]
  (urql/run-mutation (urql/make-pool-client pool-id)
                     create-template-reservations-mutation
                     {:orderId (:id order)
                      :userId (get-in order [:user :id])
                      :templateId template-id
                      :startDate start-date
                      :endDate end-date}))

(def delete-reservations-mutation
  "mutation ($ids: [UUID!]!) {
     deleteReservations(ids: $ids)
   }")

(defn delete-reservations!
  "Deletes the reservations with the given ids."
  [pool-id ids]
  (urql/run-mutation (urql/make-pool-client pool-id)
                     delete-reservations-mutation
                     {:ids (vec ids)}))

(defn delete-lines!
  "Deletes all reservations of the given lines."
  [pool-id lines]
  (delete-reservations! pool-id (mapcat :reservationIds lines)))

(def update-purpose-mutation
  "mutation ($id: UUID!, $purpose: NonEmptyString!) {
     updateOrderPurpose(id: $id, purpose: $purpose) {
       id
       purpose
     }
   }")

(defn update-purpose!
  "Replaces the purpose of a submitted order."
  [pool-id order-id purpose]
  (urql/run-mutation (urql/make-pool-client pool-id)
                     update-purpose-mutation
                     {:id order-id :purpose purpose}))

(def user-search-query
  "query ($term: String!) {
     users(term: $term) {
       items {
         id
         firstname
         lastname
         email
         isSuspended
         delegatorUser {
           id
           firstname
           lastname
         }
       }
     }
   }")

(defn use-user-search
  "Users of the pool matching `term`, the order's user can be swapped to."
  [term enabled?]
  (-> (urql/use-lazy-query user-search-query {:term term} enabled?)
      (update :data #(get-in % [:users :items]))))

(def delegation-members-query
  "query ($id: UUID!) {
     user(id: $id) {
       id
       delegationMembers {
         id
         firstname
         lastname
       }
     }
   }")

(defn use-delegation-members
  "Enabled members of the delegation, incl. its responsible user."
  [delegation-id enabled?]
  (-> (urql/use-lazy-query delegation-members-query {:id delegation-id} enabled?)
      (update :data #(get-in % [:user :delegationMembers]))))

(def swap-user-mutation
  "mutation ($id: UUID!, $userId: UUID!, $delegatedUserId: UUID) {
     swapOrderUser(id: $id, userId: $userId,
                   delegatedUserId: $delegatedUserId) {
       id
     }
   }")

(defn swap-user!
  "Hands a submitted order over to another user; `delegated-user-id` is
   required for a delegation and must be nil otherwise."
  [pool-id order-id user-id delegated-user-id]
  (urql/run-mutation (urql/make-pool-client pool-id)
                     swap-user-mutation
                     {:id order-id
                      :userId user-id
                      :delegatedUserId delegated-user-id}))
