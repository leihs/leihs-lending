require "spec_helper"
require_relative "graphql_helper"

describe "orders" do
  let(:user) { create(:user) }
  let(:pool) { create(:inventory_pool) }
  let(:model) { create(:leihs_model) }

  before { grant_pool_access(user, pool) }

  def create_order(state: "submitted", user: self.user, model: self.model, **attrs)
    order = create(:order, user: user, inventory_pool: pool, state: state, **attrs)
    create(:reservation,
      user: user,
      inventory_pool: pool,
      leihs_model: model,
      order: order,
      status: state)
    order
  end

  context "verification" do
    let(:group_manager) { create(:user) }
    let(:group_user) { create(:user) }
    let(:group) { create(:entitlement_group, inventory_pool: pool, is_verification_required: true) }
    let!(:none_required) { create_order }
    let!(:user_only) { create_order(user: group_user, model: create(:leihs_model)) }
    let!(:user_and_model) { create_order(user: group_user) }

    before do
      grant_pool_access(group_manager, pool, role: "group_manager")
      create(:entitlement_groups_direct_user, user: group_user, entitlement_group: group)
      create(:entitlement, leihs_model: model, entitlement_group: group)
    end

    def order_ids(as:, verification: nil)
      args = verification ? "(verification: [#{verification.join(", ")}])" : ""
      result = query("{ orders#{args} { items { id toBeVerified } totalCount } }",
        as.id, pool_id: pool.id)
      expect(result[:errors]).to be_nil
      result.dig(:data, :orders, :items).map { |o| o[:id] }
    end

    def ids(*orders) = orders.map { |o| o.id.to_s }

    it "flags orders to be verified" do
      result = query("{ orders { items { id toBeVerified } } }", user.id, pool_id: pool.id)
      expect(result.dig(:data, :orders, :items)).to match_array([
        {id: none_required.id.to_s, toBeVerified: false},
        {id: user_only.id.to_s, toBeVerified: false},
        {id: user_and_model.id.to_s, toBeVerified: true}
      ])
    end

    context "as lending manager" do
      it "returns all without filter" do
        expect(order_ids(as: user)).to match_array(ids(none_required, user_only, user_and_model))
      end

      it "filters by single level" do
        expect(order_ids(as: user, verification: %w[NONE_REQUIRED])).to eq(ids(none_required))
        expect(order_ids(as: user, verification: %w[USER])).to eq(ids(user_only))
        expect(order_ids(as: user, verification: %w[USER_AND_MODEL])).to eq(ids(user_and_model))
      end

      it "filters by multiple levels" do
        expect(order_ids(as: user, verification: %w[NONE_REQUIRED USER]))
          .to match_array(ids(none_required, user_only))
      end
    end

    context "as group manager" do
      it "returns only orders of users to verify" do
        expect(order_ids(as: group_manager)).to match_array(ids(user_only, user_and_model))
      end

      it "restricts requested levels to verifiable ones" do
        expect(order_ids(as: group_manager, verification: %w[NONE_REQUIRED])).to be_empty
        expect(order_ids(as: group_manager, verification: %w[NONE_REQUIRED USER_AND_MODEL]))
          .to eq(ids(user_and_model))
      end

      it "still gets any order of the pool by id" do
        result = query("{ order(id: \"#{none_required.id}\") { id } }",
          group_manager.id, pool_id: pool.id)
        expect_graphql_result(result, {order: {id: none_required.id.to_s}})
      end
    end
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

  describe "term" do
    def order_ids(term)
      result = query("{ orders(term: \"#{term}\") { items { id } totalCount } }",
        user.id, pool_id: pool.id)
      expect(result[:errors]).to be_nil
      result.dig(:data, :orders, :items).map { |o| o[:id] }
    end

    let(:borrower) do
      create(:user, firstname: "Zyxfirst", lastname: "Zyxlast",
        login: "zyxlogin", badge_id: "ZYX-123")
    end
    let!(:order) { create_order(user: borrower, purpose: "Zyxpurpose") }

    before { create_order }

    it "matches user name, login, badge id and purpose" do
      %w[zyxfirst zyxlast zyxlogin zyx-123 zyxpurpose].each do |term|
        expect(order_ids(term)).to eq([order.id.to_s])
      end
    end

    it "matches words in different fields, in any order" do
      ["zyxfirst zyxlast", " zyxlast  zyxfirst ", "zyxlast zyxpurpose"].each do |term|
        expect(order_ids(term)).to eq([order.id.to_s])
      end
    end

    it "requires every word to match" do
      expect(order_ids("zyxfirst nomatchzyx")).to eq([])
    end

    it "ignores a blank term" do
      expect(order_ids("  ").count).to eq(2)
    end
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
