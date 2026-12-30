require "spec_helper"
require_relative "../graphql_helper"

describe "order approvalBlockers" do
  let(:user) { create(:user) }
  let(:pool) { create(:inventory_pool) }
  let(:model) { create(:leihs_model) }
  let!(:item) { create(:item, leihs_model: model, inventory_pool: pool, owner: pool) }
  let(:next_monday) { Date.today.next_occurring(:monday) }

  before { grant_pool_access(user, pool) }

  def create_order(state: "submitted", target_user: user, delegated_user: nil,
    start_date: next_monday, end_date: next_monday + 4)
    order = create(:order, user: target_user, inventory_pool: pool, state: state)
    create(:reservation,
      user: target_user,
      inventory_pool: pool,
      leihs_model: model,
      order: order,
      status: state,
      delegated_user: delegated_user,
      start_date: start_date.to_s,
      end_date: end_date.to_s)
    order
  end

  def blockers(order, as: user)
    result = query(<<~GQL, as.id, pool_id: pool.id)
      { order(id: "#{order.id}") { approvalBlockers } }
    GQL
    expect(result[:errors]).to be_nil
    result.dig(:data, :order, :approvalBlockers)
  end

  def open_all_days
    days = %i[monday tuesday wednesday thursday friday saturday sunday]
    database[:workdays]
      .where(inventory_pool_id: pool.id)
      .update(days.to_h { |d| [d, true] }.merge(days.to_h { |d| [:"#{d}_orders_processing", true] }))
  end

  it "is empty for an approvable order" do
    expect(blockers(create_order)).to eq([])
  end

  it "reports only not submitted for an order in another state" do
    create(:holiday, inventory_pool: pool)
    expect(blockers(create_order(state: "approved"))).to eq(["NOT_SUBMITTED"])
  end

  it "reports expired when all reservations have ended" do
    open_all_days
    order = create_order(start_date: Date.today - 3, end_date: Date.today - 1)
    expect(blockers(order)).to eq(["EXPIRED"])
  end

  it "reports a suspended order user" do
    create(:suspension, user: user, inventory_pool: pool)
    expect(blockers(create_order)).to eq(["SUSPENDED_USER"])
  end

  it "reports a suspended delegated user" do
    delegated_user = create(:user)
    create(:suspension, user: delegated_user, inventory_pool: pool)
    expect(blockers(create_order(delegated_user: delegated_user))).to eq(["SUSPENDED_DELEGATED_USER"])
  end

  it "reports both a suspended order user and a suspended delegated user" do
    delegated_user = create(:user)
    create(:suspension, user: user, inventory_pool: pool)
    create(:suspension, user: delegated_user, inventory_pool: pool)
    expect(blockers(create_order(delegated_user: delegated_user)))
      .to eq(["SUSPENDED_USER", "SUSPENDED_DELEGATED_USER"])
  end

  it "reports a closed pool" do
    create(:holiday, inventory_pool: pool)
    expect(blockers(create_order)).to eq(["POOL_CLOSED"])
  end

  it "reports unavailable reservations" do
    create_order(target_user: create(:user))
    expect(blockers(create_order)).to eq(["UNAVAILABLE"])
  end

  it "reports several blockers at once" do
    create(:suspension, user: user, inventory_pool: pool)
    create(:holiday, inventory_pool: pool)
    create_order(target_user: create(:user))
    expect(blockers(create_order)).to eq(["SUSPENDED_USER", "POOL_CLOSED", "UNAVAILABLE"])
  end

  it "is readable by group managers" do
    group_manager = create(:user)
    grant_pool_access(group_manager, pool, role: "group_manager")
    create(:suspension, user: user, inventory_pool: pool)
    expect(blockers(create_order, as: group_manager)).to eq(["SUSPENDED_USER"])
  end
end
