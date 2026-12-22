(ns leihs.lending.client.routes.pools.models.timeline.components.bars
  (:require
   ["@@/popover" :refer [Popover PopoverAnchor PopoverContent]]
   ["lucide-react" :refer [CalendarRange Info Mail Phone]]
   ["cn" :refer [cn]]
   ["date-fns" :as date-fns]
   ["react-i18next" :refer [useTranslation]]
   [leihs.lending.client.lib.calendar :as cal]
   [leihs.lending.client.lib.date-utils :refer [date-from-iso format-date]]
   [uix.core :as uix :refer [$ defui]]
   [leihs.lending.client.routes.pools.models.timeline.components.grid :as grid]
   [leihs.lending.client.routes.pools.models.timeline.data :as data]))

(def ^:private name-highlight-style
  "Soft blue glow (Tailwind blue-400) below and right of a highlighted name in
   the first column."
  {:box-shadow "7px 6px 8px -4px oklch(70.7% 0.165 254.624 / 0.9)"})

(def ^:private bar-highlight-style
  "Glow of a highlighted bar, as `name-highlight-style` but without negative
   spread, which would hide it on the thin bar."
  {:box-shadow "4px 4px 6px 0 oklch(70.7% 0.165 254.624 / 0.9)"})

(def ^:private bar-colors
  "Bar color per kind, in the legend's order."
  [["signed" "bg-slate-500"]
   ["approved" "bg-success"]
   ["submitted" "bg-info"]
   ["late" "bg-red-500"]])

(defn- bar-kind [reservation today-key]
  (cond
    (data/late? reservation today-key) "late"
    (= "SIGNED" (:status reservation)) "signed"
    (= "APPROVED" (:status reservation)) "approved"
    :else "submitted"))

(def ^:private released-line-style
  "Dashed light red: overdue, but no longer counted as blocking."
  {:background-image "repeating-linear-gradient(90deg, var(--color-red-300) 0 6px, transparent 6px 10px)"})

(defn- label-days
  "Days the bar's label (inventory code, quantity, name, icon) covers,
   estimated."
  [{:keys [item quantity user foreign]}]
  (let [chars (+ (count (:inventoryCode item))
                 (count (data/user-name user))
                 (if (> (or quantity 1) 1) 3 0))
        px (+ (* chars 8) (if item 16 0) (if foreign 20 0) 16)]
    (js/Math.ceil (/ px grid/day-width))))

(defn- pack-lanes
  "The reservations packed into lanes, first fit in the given order. A lane
   stays busy until the end of a bar or of its label, whichever is later."
  [reservations first-day day-count today-key]
  (let [index #(date-fns/differenceInCalendarDays (date-from-iso %) first-day)]
    (->> reservations
         (reduce (fn [lanes {:keys [startDate endDate] :as reservation}]
                   (let [from (max 0 (index startDate))
                         to (max (if (data/late? reservation today-key) (dec day-count) (index endDate))
                                 (+ from (label-days reservation) -1))
                         free (first (keep-indexed (fn [i {:keys [busy-to]}]
                                                     (when (< busy-to from) i))
                                                   lanes))]
                     (if free
                       (-> lanes
                           (assoc-in [free :busy-to] to)
                           (update-in [free :reservations] conj reservation))
                       (conj lanes {:busy-to to :reservations [reservation]}))))
                 [])
         (map :reservations))))

(defui BarDetails
  "Period and user's contact of a reservation, and whether the user is a
   stranger to the group."
  [{:keys [reservation group-label]}]
  (let [[t] (useTranslation)
        {:keys [startDate endDate user foreign]} reservation
        {:keys [email phone]} user
        line (fn [icon content]
               ($ :div {:class-name "flex items-center gap-2"}
                  ($ icon {:class-name "size-4 shrink-0 text-muted-foreground"})
                  content))]
    ($ :div {:class-name "flex flex-col gap-1.5"}
       ($ :div {:class-name "font-semibold"} (data/user-name user))
       (line CalendarRange
             ($ :span (format-date t (date-from-iso startDate))
                " – "
                (format-date t (date-from-iso endDate))))
       (when email
         (line Mail ($ :a {:href (str "mailto:" email) :class-name "underline"} email)))
       (when phone
         (line Phone ($ :a {:href (str "tel:" phone) :class-name "underline"} phone)))
       (when foreign
         (line Info ($ :span {:data-test-id "timeline-reservation-foreign"}
                       (t "timeline.foreign" #js {:group group-label})))))))

(defui Bar
  "A reservation as a bar over its days, labelled above with the item's
   inventory code and the user at the start of its shown part. Late ones
   extend lighter to the end of the range, as their return is open, and dashed
   from when they no longer count as blocking. Highlighted ones glow. Clicking it shows its details."
  [{:keys [reservation group-label first-day day-count today-key highlighted]}]
  (let [[t] (useTranslation)
        [open? set-open!] (uix/use-state false)
        open! #(set-open! true)
        {:keys [startDate endDate releaseDate quantity user item foreign]} reservation
        late (data/late? reservation today-key)
        last-key (cal/day-key (date-fns/addDays first-day (dec day-count)))
        day-before #(cal/day-key (date-fns/subDays (date-from-iso %) 1))
        style (grid/span-style first-day day-count startDate endDate)
        late-style (when late
                     (grid/span-style first-day day-count
                                      (cal/day-key (date-fns/addDays (date-from-iso endDate) 1))
                                      (if releaseDate (day-before releaseDate) last-key)))
        released-style (when (and late releaseDate)
                         (grid/span-style first-day day-count releaseDate last-key))
        spans (remove nil? [style late-style released-style])
        start (if (seq spans) (apply min (map :left spans)) 0)
        end (apply max start (map #(+ (:left %) (:width %)) spans))
        segment (fn [style props]
                  ($ :div (merge props
                                 {:on-click open!
                                  :class-name (cn "pointer-events-auto absolute inset-y-0 cursor-pointer" (:class-name props))
                                  :style (merge style {:left (- (:left style) start)} (:style props))})))
        kind (bar-kind reservation today-key)
        color (get (into {} bar-colors) kind)]
    ($ Popover {:open open? :on-open-change set-open!}
       ($ :div {:class-name "pointer-events-none absolute inset-0"
                :data-test-id "timeline-reservation"
                :data-kind kind}
          ($ :div {:class-name (cn "absolute bottom-1 flex flex-col items-start rounded-md"
                                   (when highlighted "z-10"))
                   :style {:left start}
                   :data-highlighted highlighted}
             ($ PopoverAnchor {:asChild true}
                ($ :button {:type "button"
                            :on-click open!
                            :class-name "pointer-events-auto flex cursor-pointer items-center gap-1 whitespace-nowrap text-sm"}
                   (when item
                     ($ :span {:class-name (cn "rounded px-1 text-xs text-white" color)}
                        (:inventoryCode item)))
                   ($ :span {:class-name (cn "px-1" (when highlighted "font-medium"))
                             :data-test-id "timeline-reservation-user"}
                      (when (> quantity 1) (str quantity "× "))
                      (data/user-name user))
                   (when foreign
                     ($ Info {:class-name "size-4 text-muted-foreground"
                              :aria-label (t "timeline.foreign" #js {:group group-label})}))))
             ($ :div {:class-name "relative h-1.5 rounded"
                      :style (merge {:width (- end start)}
                                    (when highlighted bar-highlight-style))}
                (when late-style
                  (segment late-style {:class-name "bg-red-300"}))
                (when released-style
                  (segment released-style {:style released-line-style
                                           :data-test-id "timeline-reservation-released"}))
                (when style
                  (segment style {:class-name (cn "rounded" color)})))))
       ($ PopoverContent {:align "start"
                          :class-name "w-auto text-sm"
                          :data-test-id "timeline-reservation-details"}
          ($ BarDetails {:reservation reservation :group-label group-label})))))

(defui Legend
  "The bar colors; late and released only when present."
  [{:keys [late? released?]}]
  (let [[t] (useTranslation)]
    ($ :div {:class-name "ml-auto flex flex-wrap items-center gap-4 text-sm text-muted-foreground"
             :data-test-id "timeline-legend"}
       (for [[k color] bar-colors
             :when (or late? (not= "late" k))]
         ($ :span {:key k :class-name "flex items-center gap-1.5"}
            ($ :span {:class-name (cn "h-1.5 w-5 rounded" color)})
            (t (str "timeline.status." k))))
       (when released?
         ($ :span {:class-name "flex items-center gap-1.5"}
            ($ :span {:class-name "h-1.5 w-5" :style released-line-style})
            (t "timeline.status.released"))))))

(defui ReservationLabel
  "Start date (unless `show-date` is false), user's name and quantity, jumping
   to the start date."
  [{:keys [reservation show-date quantity highlighted on-jump]}]
  (let [[t] (useTranslation)
        {:keys [startDate user]} reservation]
    ($ :button {:type "button"
                :class-name "group flex min-w-0 cursor-pointer items-center gap-2 pl-3 text-left text-sm"
                :title (t "timeline.jump-to-start")
                :data-test-id "timeline-reservation-label"
                :on-click #(on-jump startDate)}
       ($ :span {:class-name "w-10 shrink-0 tabular-nums text-muted-foreground"
                 :data-test-id "timeline-label-date"}
          (when show-date
            (t "common.date.formatDateShort" #js {:val (date-from-iso startDate)})))
       ($ :span {:class-name (cn "flex min-w-0 items-center gap-2"
                                 (when highlighted "rounded px-1 font-medium"))
                 :style (when highlighted name-highlight-style)}
          ($ :span {:class-name "truncate underline decoration-muted-foreground/50 decoration-dotted underline-offset-4 group-hover:decoration-solid group-hover:decoration-foreground"}
             (data/user-name user))
          (when (> quantity 1)
            ($ :span {:class-name "shrink-0 font-normal text-muted-foreground"
                      :data-test-id "timeline-label-quantity"}
               (str quantity "×")))))))

(defn- list-labels
  "Reservation id -> its label's props, for the first of each run of
   consecutive reservations of a user with the same start date."
  [reservations highlight]
  (let [runs (partition-by (juxt :startDate (comp :id :user)) reservations)]
    (into {}
          (for [[run previous] (map vector runs (cons nil runs))
                :let [{:keys [id startDate] :as reservation} (first run)]]
            [id {:reservation reservation
                 :show-date (not= startDate (:startDate (first previous)))
                 :quantity (apply + (map #(or (:quantity %) 1) run))
                 :highlighted (boolean (some (comp highlight :id) run))}]))))

(defui GroupBars
  "The group's reservations shown in the range. Layout \"list\": one per line,
   labelled in the first column (see `list-labels`). Layout \"compact\": packed
   into lanes (see `pack-lanes`), unlabelled."
  [{:keys [label reservations layout highlight days first-day today-key on-jump]}]
  (let [day-count (count days)
        last-key (cal/day-key (last days))
        first-key (cal/day-key first-day)
        shown (->> reservations
                   (filter (fn [{:keys [startDate endDate] :as r}]
                             (let [end (if (data/late? r today-key) last-key endDate)]
                               (and (<= (compare startDate last-key) 0)
                                    (>= (compare end first-key) 0))))))
        compact (= "compact" layout)
        lanes (if compact
                (pack-lanes shown first-day day-count today-key)
                (map vector shown))
        labels (when-not compact (list-labels shown highlight))]
    (when (seq shown)
      ($ :div {:class-name "border-b"
               :data-test-id "timeline-group-reservations"}
         ($ :div {:class-name "flex h-8"}
            ($ grid/LabelCell {:class-name "text-sm font-semibold text-muted-foreground"}
               label)
            ($ grid/DayCells {:days days :today-key today-key}))
         (for [lane lanes
               :let [id (:id (first lane))
                     lane-label (get labels id)]]
           ($ :div {:key id :class-name "flex" :data-test-id "timeline-lane"}
              ($ grid/LabelCell
                 (when lane-label
                   ($ ReservationLabel (assoc lane-label :on-jump on-jump))))
              ($ :div {:class-name "relative h-8"
                       :style {:width (* grid/day-width day-count)}}
                 ($ :div {:class-name "absolute inset-0 flex"}
                    ($ grid/DayCells {:days days :today-key today-key}))
                 (for [reservation lane]
                   ($ Bar {:key (:id reservation)
                           :reservation reservation
                           :group-label label
                           :first-day first-day
                           :day-count day-count
                           :today-key today-key
                           :highlighted (contains? highlight (:id reservation))})))))))))
