(ns leihs.lending.client.routes.pools.orders.edit.data
  (:require
   [leihs.lending.client.lib.urql :as urql]
   [promesa.core :as p]))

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

(defn delegated-user
  "STUB: a placeholder for a delegation, until the backend provides the order's
   delegated user."
  [order]
  (when (get-in order [:user :delegatorUser])
    {:firstname "Delegated" :lastname "user – stub"}))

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

(defn use-model-availability
  "Loads the booking calendar of a single model, as it looks once the
   reservations being edited are taken out of it."
  [variables enabled?]
  (-> (urql/use-lazy-query model-availability-query variables enabled?)
      (update :data #(-> % :model :availability))))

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
  "Loads the booking calendar telling whether all the given reservations can be
   served, day by day."
  [variables enabled?]
  (-> (urql/use-lazy-query reservations-availability-query variables enabled?)
      (update :data :availability)))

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
   being edited taken out of it."
  [model-ids {:keys [start-date end-date user-id exclude-reservation-ids]} enabled?]
  (let [var-names (mapv #(str "m" %) (range (count model-ids)))
        {:keys [data] :as result}
        (urql/use-lazy-query (lines-availability-query var-names)
                             (merge {:startDate start-date
                                     :endDate end-date
                                     :userId user-id
                                     :excludeReservationIds exclude-reservation-ids}
                                    (zipmap (map keyword var-names) model-ids))
                             (and enabled? (seq model-ids)))]
    (assoc result :data
           (when data
             (zipmap model-ids
                     (map #(get-in data [(keyword %) :periodAvailability])
                          var-names))))))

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
   range — `quantity` per line if given, else the line's own quantity, and of
   `model-id` if given, else the line's own model. Runs as one request and thus
   one transaction."
  [pool-id order lines {:keys [start-date end-date quantity model-id]}]
  (let [model-of #(or model-id (get-in % [:model :id]))
        model-ids (vec (distinct (map model-of lines)))
        var-names (mapv #(str "modelId" %) (range (count model-ids)))
        var-of (zipmap model-ids var-names)
        model-vars (for [line lines
                         _ (range (or quantity (:quantity line)))]
                     (var-of (model-of line)))]
    (urql/run-mutation (urql/make-pool-client pool-id)
                       (update-lines-mutation var-names model-vars)
                       (merge {:orderId (:id order)
                               :userId (get-in order [:user :id])
                               :startDate start-date
                               :endDate end-date
                               :ids (vec (mapcat :reservationIds lines))}
                              (zipmap (map keyword var-names) model-ids)))))

(def model-search-query
  "query ($term: String!, $startDate: Date!, $endDate: Date!, $userId: UUID!) {
     models(term: $term) {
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
   }")

(defn- stub-templates
  "STUB: one fake template per search term, until the backend provides them."
  [term]
  [{:id (str "stub-template-" term)
    :name (str "Vorlage «" term "» (stub)")}])

(defn use-model-search
  "Models and templates matching `term`, as groups `{:label :items}` for the
   search field of the add-reservation form. Models carry their availability
   over the date range for the user."
  [term {:keys [start-date end-date user-id]} enabled?]
  (let [{:keys [data] :as result} (urql/use-lazy-query model-search-query
                                                       {:term term
                                                        :startDate start-date
                                                        :endDate end-date
                                                        :userId user-id}
                                                       enabled?)]
    (assoc result :data
           (when data
             [{:label :models
               :items (mapv #(-> (dissoc % :periodAvailability)
                                 (merge (:periodAvailability %))
                                 (assoc :kind :model))
                            (:models data))}
              {:label :templates
               :items (mapv #(assoc % :kind :template) (stub-templates term))}]))))

(defn- stub-category [name & children]
  {:id (str "stub-category-" name)
   :name name
   :stub? true
   :children (vec children)})

(def ^:private stub-category-tree
  [(stub-category "Audio"
                  (stub-category "Kopfhörer")
                  (stub-category "Lautsprecher"
                                 (stub-category "Aktivlautsprecher")
                                 (stub-category "Passivlautsprecher"))
                  (stub-category "Mikrophone"))
   (stub-category "Audio & Video Verteiler"
                  (stub-category "Kabel"))
   (stub-category "AV Produktionshilfsmittel"
                  (stub-category "Stative"))
   (stub-category "Beleuchtungstechnik"
                  (stub-category "Scheinwerfer"))
   (stub-category "Campus Card")
   (stub-category "Effektgeräte Veranstaltungstechnik")])

(defn use-category-tree
  "STUB: a fixed category tree (`:id :name :children`), until the backend
   provides the pool's categories."
  []
  {:data stub-category-tree :ready? true :error? false})

(def catalog-models-query
  "query ($term: String, $categoryId: UUID, $startDate: Date!, $endDate: Date!,
          $userId: UUID!) {
     models(term: $term, categoryId: $categoryId) {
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
   }")

(defn use-catalog-models
  "Models of the `category` (with its descendants) matching `term`, with their
   availability over the date range for the user. Stub categories are ignored
   (see `use-category-tree`)."
  [term category {:keys [start-date end-date user-id]} enabled?]
  (-> (urql/use-lazy-query catalog-models-query
                           {:term term
                            :categoryId (when-not (:stub? category) (:id category))
                            :startDate start-date
                            :endDate end-date
                            :userId user-id}
                           enabled?)
      (update :data (fn [data]
                      (some->> (:models data)
                               (mapv #(-> (dissoc % :periodAvailability)
                                          (merge (:periodAvailability %)))))))))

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

(def delete-reservations-mutation
  "mutation ($ids: [UUID!]!) {
     deleteReservations(ids: $ids)
   }")

(defn delete-lines!
  "Deletes all reservations of the given lines."
  [pool-id lines]
  (urql/run-mutation (urql/make-pool-client pool-id)
                     delete-reservations-mutation
                     {:ids (vec (mapcat :reservationIds lines))}))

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
   }")

(defn use-user-search
  "Users of the pool matching `term`, the order's user can be swapped to."
  [term enabled?]
  (-> (urql/use-lazy-query user-search-query {:term term} enabled?)
      (update :data :users)))

(defn delegation-members
  "STUB: the delegation's responsible user as its only member, until the
   backend provides the members."
  [delegation]
  (some-> (:delegatorUser delegation) vector))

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
