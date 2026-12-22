(ns leihs.lending.server.graphql.queries
  (:require
   [leihs.lending.server.middlewares.authorize :refer [wrap-resolver-lending-manager]]
   [leihs.lending.server.resources.app-settings :as app-settings]
   [leihs.lending.server.resources.availability :as availability]
   [leihs.lending.server.resources.categories :as categories]
   [leihs.lending.server.resources.contracts :as contracts]
   [leihs.lending.server.resources.entitlement-groups :as entitlement-groups]
   [leihs.lending.server.resources.items :as items]
   [leihs.lending.server.resources.models :as models]
   [leihs.lending.server.resources.options :as options]
   [leihs.lending.server.resources.orders :as orders]
   [leihs.lending.server.resources.reminders :as reminders]
   [leihs.lending.server.resources.reservations :as reservations]
   [leihs.lending.server.resources.templates :as templates]
   [leihs.lending.server.resources.users :as users]
   [leihs.lending.server.resources.visits :as visits]))

(def resolvers
  {:approval-blockers orders/approval-blockers
   :availability availability/get-calendar
   :availability-changes availability/get-multiple
   :borrowable-quantity models/get-borrowable-quantity
   :categories categories/get-multiple
   :contract contracts/get-one
   :contracts contracts/get-multiple
   :current-user users/get-current
   :entitlement-group entitlement-groups/get-one
   :item items/get-one
   :model models/get-one
   :model-image-url models/get-image-url
   :model-thumbnail-url models/get-thumbnail-url
   :models models/get-multiple
   :option options/get-one
   :option-image-url options/get-image-url
   :option-thumbnail-url options/get-thumbnail-url
   :order orders/get-one
   :orders orders/get-multiple
   :period-availability availability/get-period
   :reminders reminders/get-multiple
   :reservation-lines reservations/get-lines
   :reservation-status reservations/get-status
   :reservations reservations/get-multiple
   :templates templates/get-multiple
   :today app-settings/get-today
   :user users/get-one
   :users users/get-multiple
   :visit (wrap-resolver-lending-manager visits/get-one)
   :visits (wrap-resolver-lending-manager visits/get-multiple)})
