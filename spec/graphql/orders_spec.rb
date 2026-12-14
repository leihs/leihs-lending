require "spec_helper"
require_relative "graphql_helper"

describe "orders" do
  let(:user) { create(:user) }
  let(:pool) { create(:inventory_pool) }
  let(:model) { create(:leihs_model) }

  before { grant_pool_access(user, pool) }

  def create_order(state: "submitted", **attrs)
    order = create(:order, user: user, inventory_pool: pool, state: state, **attrs)
    create(:reservation,
      user: user,
      inventory_pool: pool,
      leihs_model: model,
      order: order,
      status: state)
    order
  end

  it "returns orders for pool" do
    order = create_order
    result = query(<<~GQL, user.id, pool_id: pool.id)
      { orders { items { id state purpose } totalCount } }
    GQL
    expect_graphql_result(result, {
      orders: {
        items: [{id: order.id.to_s, state: "SUBMITTED", purpose: order.purpose}],
        totalCount: 1
      }
    })
  end

  it "filters by state" do
    create_order(state: "submitted")
    approved = create_order(state: "approved")
    result = query(<<~GQL, user.id, pool_id: pool.id)
      { orders(states: [APPROVED]) { items { id } totalCount } }
    GQL
    expect_graphql_result(result, {orders: {items: [{id: approved.id.to_s}], totalCount: 1}})
  end

  it "includes orders created on the end date" do
    order = create_order(created_at: Date.today.to_time + 23 * 3600)
    create_order(created_at: (Date.today + 1).to_time)
    result = query(<<~GQL, user.id, pool_id: pool.id)
      { orders(endDate: "#{Date.today}") { items { id } totalCount } }
    GQL
    expect_graphql_result(result, {orders: {items: [{id: order.id.to_s}], totalCount: 1}})
  end

  it "paginates" do
    3.times { create_order }
    result = query(<<~GQL, user.id, pool_id: pool.id)
      { orders(page: 1, perPage: 2) { items { id } totalCount } }
    GQL
    expect(result[:errors]).to be_nil
    expect(result.dig(:data, :orders, :items).size).to eq(2)
    expect(result.dig(:data, :orders, :totalCount)).to eq(3)
  end

  it "returns reservations with model, quantity and user" do
    order = create_order
    reservation = Reservation.where(order_id: order.id).first
    result = query(<<~GQL, user.id, pool_id: pool.id)
      { orders { items { reservations { id quantity model { id name } user { id } } } totalCount } }
    GQL
    expect_graphql_result(result, {
      orders: {
        items: [{
          reservations: [{
            id: reservation.id.to_s,
            quantity: reservation.quantity,
            model: {id: model.id.to_s, name: model.product},
            user: {id: user.id.to_s}
          }]
        }],
        totalCount: 1
      }
    })
  end

  it "returns reservations with option" do
    option = create(:option, inventory_pool: pool)
    order = create(:order, user: user, inventory_pool: pool, state: "submitted")
    create(:reservation,
      user: user,
      inventory_pool: pool,
      leihs_model: nil,
      option_id: option.id,
      order: order,
      status: "submitted")
    reservation = Reservation.where(order_id: order.id).first
    result = query(<<~GQL, user.id, pool_id: pool.id)
      { orders { items { reservations { id option { id name } } } totalCount } }
    GQL
    expect_graphql_result(result, {
      orders: {
        items: [{
          reservations: [{
            id: reservation.id.to_s,
            option: {id: option.id.to_s, name: option.product}
          }]
        }],
        totalCount: 1
      }
    })
  end

  it "returns user on order" do
    create_order
    result = query(<<~GQL, user.id, pool_id: pool.id)
      { orders { items { user { id email } } totalCount } }
    GQL
    expect_graphql_result(result, {
      orders: {items: [{user: {id: user.id.to_s, email: user.email}}], totalCount: 1}
    })
  end

  describe "delegatedUser" do
    def query_delegated_user(order_id)
      query(<<~GQL, user.id, pool_id: pool.id)
        { order(id: "#{order_id}") { user { id } delegatedUser { id } } }
      GQL
    end

    it "returns the reservations' delegated user, not the orderer" do
      delegator = create(:user)
      delegation = create(:user, delegator_user_id: delegator.id)
      grant_pool_access(delegation, pool)
      order = create(:order, user: delegation, inventory_pool: pool, state: "submitted")
      create(:reservation,
        user: delegation,
        delegated_user: delegator,
        inventory_pool: pool,
        leihs_model: model,
        order: order,
        status: "submitted")

      expect_graphql_result(query_delegated_user(order.id), {
        order: {user: {id: delegation.id.to_s}, delegatedUser: {id: delegator.id.to_s}}
      })
    end

    it "is null for a normal user" do
      order = create_order
      expect_graphql_result(query_delegated_user(order.id), {
        order: {user: {id: user.id.to_s}, delegatedUser: nil}
      })
    end
  end
end
