require "spec_helper"
require_relative "../graphql_helper"

describe "updateReservations" do
  let(:user) { create(:user) }
  let(:lending_manager) { create(:user) }
  let(:group_manager) { create(:user) }
  let(:pool) { create(:inventory_pool) }
  let(:model) { lendable_model }
  let(:start_date) { Date.today.next_occurring(:monday) }
  let(:end_date) { start_date + 4 }
  let(:order) { create_order }

  before do
    grant_pool_access(user, pool, role: "customer")
    grant_pool_access(lending_manager, pool)
    grant_pool_access(group_manager, pool, role: "group_manager")
  end

  def lendable_model(items: 1)
    create(:leihs_model).tap do |m|
      items.times { create(:item, leihs_model: m, inventory_pool: pool, owner: pool) }
    end
  end

  def create_order(for_user: user, inventory_pool: pool, state: "submitted")
    create(:order, user: for_user, inventory_pool: inventory_pool, state: state)
  end

  def create_reservation(leihs_model: model, of_order: order, **attrs)
    create(:reservation,
      user: of_order.user,
      inventory_pool: of_order.inventory_pool,
      leihs_model: leihs_model,
      order: of_order,
      status: of_order.state,
      start_date: start_date.to_s,
      end_date: end_date.to_s,
      **attrs)
  end

  def reserve_for_other_user(leihs_model, start_date:, end_date:)
    create_reservation(leihs_model: leihs_model,
      of_order: create_order(for_user: create(:user)),
      start_date: start_date.to_s,
      end_date: end_date.to_s)
  end

  def update(reservations, as: group_manager, **args)
    variables = {ids: reservations.map(&:id),
                 startDate: start_date.to_s,
                 endDate: end_date.to_s}.merge(args)
    query(<<~GQL, as.id, pool_id: pool.id, variables: variables)
      mutation ($ids: [UUID!]!, $startDate: Date!, $endDate: Date!,
                $quantity: Int, $modelId: UUID) {
        updateReservations(ids: $ids, startDate: $startDate, endDate: $endDate,
                           quantity: $quantity, modelId: $modelId) {
          id
        }
      }
    GQL
  end

  def reservations_of_order
    Reservation.where(order_id: order.id).all
  end

  def snapshot
    reservations_of_order.map(&:values).sort_by { |v| v[:id] }
  end

  def expect_rejected(message, status: 422)
    before = snapshot
    result = yield
    expect_graphql_error(result, status: status)
    expect(result.dig(:errors, 0, :message)).to eq(message)
    expect(snapshot).to eq(before)
  end

  describe "as group manager" do
    it "moves a reservation of the only item by a day, keeping its other fields" do
      pickup_location_id = SecureRandom.uuid
      database[:pickup_locations].insert(
        id: pickup_location_id, inventory_pool_id: pool.id, name: "Desk"
      )
      old = create_reservation(line_purpose: "Shooting", pickup_location_id: pickup_location_id)

      result = update([old], startDate: (start_date + 1).to_s, endDate: (end_date + 1).to_s)

      expect_graphql_result(result, {updateReservations: [{id: old.id}]})
      reservation = reservations_of_order.sole
      expect(reservation.id).to eq(old.id)
      expect(reservation.start_date).to eq(start_date + 1)
      expect(reservation.end_date).to eq(end_date + 1)
      expect(reservation.line_purpose).to eq("Shooting")
      expect(reservation.pickup_location_id).to eq(pickup_location_id)
      expect(reservation.status).to eq("submitted")
    end

    it "fails for a period in which another user has reserved the item" do
      old = create_reservation
      reserve_for_other_user(model, start_date: start_date + 7, end_date: end_date + 7)

      expect_rejected("Not available") do
        update([old], startDate: (start_date + 7).to_s, endDate: (end_date + 7).to_s)
      end
    end

    it "raises the quantity up to the available one, but not beyond" do
      two_items = lendable_model(items: 2)
      old = create_reservation(leihs_model: two_items)

      expect_rejected("Not available") { update([old], quantity: 3) }

      result = update([old], quantity: 2)
      expect(result[:errors]).to be_nil
      expect(reservations_of_order.size).to eq(2)
    end

    it "counts the order's other reservations of the model" do
      two_items = lendable_model(items: 2)
      old = create_reservation(leihs_model: two_items)
      create_reservation(leihs_model: two_items)

      expect_rejected("Not available") { update([old], quantity: 2) }
    end

    it "swaps to an available model only" do
      old = create_reservation
      reserved = lendable_model
      reserve_for_other_user(reserved, start_date: start_date, end_date: end_date)
      free = lendable_model

      expect_rejected("Not available") { update([old], modelId: reserved.id) }

      result = update([old], modelId: free.id)
      expect(result[:errors]).to be_nil
      expect(reservations_of_order.sole.model_id).to eq(free.id)
    end

    it "changes nothing when only one of several models is unavailable" do
      other_model = lendable_model
      old = [create_reservation, create_reservation(leihs_model: other_model)]
      reserve_for_other_user(other_model, start_date: start_date + 7, end_date: end_date + 7)

      expect_rejected("Not available") do
        update(old, startDate: (start_date + 7).to_s, endDate: (end_date + 7).to_s)
      end
    end
  end

  describe "as lending manager" do
    it "overbooks by raising the quantity with copies of the reservation" do
      old = create_reservation(line_purpose: "Shooting")

      result = update([old], as: lending_manager, quantity: 3)

      expect(result[:errors]).to be_nil
      reservations = reservations_of_order
      expect(result.dig(:data, :updateReservations).map { |r| r[:id] })
        .to match_array(reservations.map(&:id))
      expect(reservations.size).to eq(3)
      expect(reservations.map(&:id)).to include(old.id)
      expect(reservations.map(&:model_id)).to all(eq(model.id))
      expect(reservations.map(&:quantity)).to all(eq(1))
      expect(reservations.map(&:line_purpose)).to all(eq("Shooting"))
    end

    it "lowers the quantity" do
      old = Array.new(3) { create_reservation }

      result = update(old, as: lending_manager, quantity: 1)

      expect(result[:errors]).to be_nil
      expect(old.map(&:id)).to include(reservations_of_order.sole.id)
    end

    it "moves reservations of several models, keeping each model" do
      other_model = lendable_model
      old = [create_reservation, create_reservation(leihs_model: other_model)]

      result = update(old, as: lending_manager,
        startDate: (start_date + 7).to_s, endDate: (end_date + 7).to_s)

      expect(result[:errors]).to be_nil
      expect(reservations_of_order.to_h { |r| [r.id, r.model_id] })
        .to eq(old.to_h { |r| [r.id, r.model_id] })
      expect(reservations_of_order.map(&:start_date)).to all(eq(start_date + 7))
      expect(reservations_of_order.map(&:end_date)).to all(eq(end_date + 7))
    end
  end

  describe "validation" do
    it "fails for a reservation of another pool" do
      foreign_order = create_order(inventory_pool: create(:inventory_pool))
      foreign = create_reservation(of_order: foreign_order)
      old = create_reservation

      expect_rejected("Reservation not found", status: 404) { update([old, foreign]) }
    end

    it "fails for reservations of different orders" do
      other = create_reservation(of_order: create_order)
      old = create_reservation

      expect_rejected("Reservations belong to different orders") do
        update([old, other], as: lending_manager, quantity: 1)
      end
      expect(Reservation.where(id: other.id).count).to eq(1)
    end

    it "fails for an approved reservation" do
      approved = create_reservation(of_order: create_order(state: "approved"))

      expect_rejected("Reservation is not in submitted state") { update([approved]) }
    end

    it "fails when the end date is before the start date" do
      old = create_reservation

      expect_rejected("End date must not be before start date") do
        update([old], endDate: (start_date - 1).to_s)
      end
    end

    it "fails for a quantity below 1" do
      old = create_reservation

      expect_rejected("Quantity must be at least 1") { update([old], quantity: 0) }
    end

    it "fails for a quantity with several models" do
      old = [create_reservation, create_reservation(leihs_model: lendable_model)]

      expect_rejected("Quantity requires a single model") { update(old, quantity: 2) }
    end

    it "fails for a model without lendable items in the pool" do
      old = create_reservation

      expect_rejected("Model not available in this pool") do
        update([old], as: lending_manager, modelId: create(:leihs_model).id)
      end
    end
  end
end
