require "spec_helper"
require_relative "../graphql_helper"

describe "createTemplateReservations" do
  let(:user) { create(:user) }
  let(:customer) { create(:user) }
  let(:pool) { create(:inventory_pool) }
  let(:template) { create(:template, inventory_pool: pool) }
  let(:order) { create_order }
  let(:start_date) { Date.today.next_occurring(:monday) }
  let(:end_date) { start_date + 4 }

  before { grant_pool_access(user, pool) }

  def create_order(state: "submitted", inventory_pool: pool)
    create(:order, user: customer, inventory_pool: inventory_pool, state: state)
  end

  def lendable_model(product, inventory_pool: pool)
    create(:leihs_model, product: product).tap do |m|
      create(:item, leihs_model: m, inventory_pool: inventory_pool, owner: inventory_pool)
    end
  end

  def link(model, quantity: 1, to: template)
    ModelLink.create(model_group_id: to.id, model_id: model.id, quantity: quantity)
  end

  def create_reservations(template_id: template.id, order_id: order.id, as: user)
    order_arg = order_id && %(orderId: "#{order_id}")
    query(<<~GQL, as.id, pool_id: pool.id)
      mutation {
        createTemplateReservations(
          #{order_arg} userId: "#{customer.id}" templateId: "#{template_id}"
          startDate: "#{start_date}" endDate: "#{end_date}"
        ) { id quantity model { name } }
      }
    GQL
  end

  def created(result)
    expect(result[:errors]).to be_nil
    result.dig(:data, :createTemplateReservations)
  end

  def expect_failure(result, status)
    expect_graphql_error(result, status: status)
    expect(Reservation.where(user_id: customer.id).count).to eq(0)
  end

  it "adds one reservation per unit of each model, by model name" do
    link(lendable_model("Tripod"))
    link(lendable_model("Camera"), quantity: 2)

    rows = created(create_reservations)
    expect(rows.map { |r| r[:model][:name] }).to eq(%w[Camera Camera Tripod])
    expect(rows.map { |r| r[:quantity] }).to all(eq(1))

    reservations = Reservation.where(order_id: order.id).all
    expect(reservations.map(&:id)).to match_array(rows.map { |r| r[:id] })
    expect(reservations).to all(have_attributes(
      user_id: customer.id,
      inventory_pool_id: pool.id,
      status: "submitted",
      type: "ItemLine",
      item_id: nil,
      start_date: start_date,
      end_date: end_date
    ))
  end

  it "creates approved reservations without an order" do
    link(lendable_model("Camera"))

    rows = created(create_reservations(order_id: nil))
    expect(Reservation.where(id: rows.map { |r| r[:id] }).all)
      .to contain_exactly(have_attributes(order_id: nil, status: "approved"))
  end

  it "skips models not lendable in the pool" do
    link(lendable_model("Camera"))
    link(lendable_model("Elsewhere", inventory_pool: create(:inventory_pool)))
    link(create(:leihs_model, product: "Without items"))

    expect(created(create_reservations).map { |r| r[:model][:name] }).to eq(["Camera"])
  end

  it "lets a lending manager overbook" do
    link(lendable_model("Camera"), quantity: 3)

    expect(created(create_reservations).size).to eq(3)
  end

  it "fails when no model is lendable in the pool" do
    link(lendable_model("Elsewhere", inventory_pool: create(:inventory_pool)))

    expect_failure(create_reservations, 422)
  end

  it "fails when the template belongs to another pool" do
    other = create(:template, inventory_pool: create(:inventory_pool))
    link(lendable_model("Camera"), to: other)

    expect_failure(create_reservations(template_id: other.id), 404)
  end

  it "fails for a category" do
    category = create(:category)
    link(lendable_model("Camera"), to: category)

    expect_failure(create_reservations(template_id: category.id), 404)
  end

  it "fails when the order belongs to another pool" do
    link(lendable_model("Camera"))
    other_order = create_order(inventory_pool: create(:inventory_pool))

    expect_failure(create_reservations(order_id: other_order.id), 404)
  end

  it "fails when the order is not in submitted state" do
    link(lendable_model("Camera"))

    expect_failure(create_reservations(order_id: create_order(state: "approved").id), 422)
  end

  it "fails for a group manager" do
    group_manager = create(:user)
    grant_pool_access(group_manager, pool, role: "group_manager")
    link(lendable_model("Camera"))

    expect_failure(create_reservations(as: group_manager), 403)
  end
end
