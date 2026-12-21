require "spec_helper"
require_relative "graphql_helper"

describe "contracts" do
  let(:user) { create(:user) }
  let(:pool) { create(:inventory_pool) }
  let(:model) { create(:leihs_model) }

  before { grant_pool_access(user, pool) }

  def create_contract(state: "open", user: self.user, delegated_user: nil, reservation: {}, **attrs)
    Sequel::Model.db.transaction do
      db_with_disabled_triggers do
        contract = create(:contract, user: user, inventory_pool: pool, state: state, **attrs)
        create(:reservation,
          user: user,
          delegated_user: delegated_user,
          inventory_pool: pool,
          leihs_model: model,
          order: nil,
          contract_id: contract.id,
          status: (state == "closed") ? "closed" : "signed",
          **reservation)
        contract
      end
    end
  end

  it "returns contracts for pool" do
    contract = create_contract
    result = query(<<~GQL, user.id, pool_id: pool.id)
      { contracts { items { id state purpose } totalCount } }
    GQL
    expect_graphql_result(result, {
      contracts: {
        items: [{id: contract.id.to_s, state: "OPEN", purpose: contract.purpose}],
        totalCount: 1
      }
    })
  end

  it "filters by state" do
    create_contract(state: "open")
    closed = create_contract(state: "closed")
    result = query(<<~GQL, user.id, pool_id: pool.id)
      { contracts(state: CLOSED) { items { id } totalCount } }
    GQL
    expect_graphql_result(result, {contracts: {items: [{id: closed.id.to_s}], totalCount: 1}})
  end

  it "filters by term" do
    create_contract(purpose: "special research grant")
    create_contract(purpose: "unrelated")
    result = query(<<~GQL, user.id, pool_id: pool.id)
      { contracts(term: "research") { items { purpose } totalCount } }
    GQL
    expect_graphql_result(result, {contracts: {items: [{purpose: "special research grant"}], totalCount: 1}})
  end

  describe "term" do
    def search(term)
      query(<<~GQL, user.id, pool_id: pool.id)
        { contracts(term: "#{term}") { items { id } totalCount } }
      GQL
    end

    def expect_found(term, contract)
      expect_graphql_result(search(term), {contracts: {items: [{id: contract.id.to_s}], totalCount: 1}})
    end

    before { create_contract }

    it "matches compact id" do
      contract = create_contract
      expect_found(contract.compact_id, contract)
    end

    it "matches user name, login and badge id" do
      borrower = create(:user, firstname: "Zyxfirst", lastname: "Zyxlast",
        login: "zyxlogin", badge_id: "ZYX-123")
      contract = create_contract(user: borrower)
      %w[zyxfirst zyxlast zyxlogin zyx-123].each { |term| expect_found(term, contract) }
    end

    it "matches delegated user" do
      delegator = create(:user, lastname: "Zyxdelegator")
      delegation = create(:user, delegator_user_id: delegator.id)
      contract = create_contract(user: delegation, delegated_user: delegator)
      expect_found("zyxdelegator", contract)
    end

    it "matches model" do
      other_model = create(:leihs_model, manufacturer: "Zyxmaker", product: "Zyxproduct", version: "Zyxversion")
      contract = create_contract(reservation: {leihs_model: other_model})
      %w[zyxmaker zyxproduct zyxversion].each { |term| expect_found(term, contract) }
    end

    it "matches option" do
      option = create(:option, inventory_pool: pool, product: "Zyxoption", version: "Zyxoptver")
      contract = create_contract(reservation: {leihs_model: nil, option_id: option.id})
      %w[zyxoption zyxoptver].each { |term| expect_found(term, contract) }
    end

    it "matches item inventory code" do
      item = create(:item, leihs_model: model, inventory_pool: pool, owner: pool, inventory_code: "ZYXINV1")
      contract = create_contract(reservation: {item_id: item.id})
      expect_found("zyxinv", contract)
    end

    it "matches order purpose" do
      order = create(:order, user: user, inventory_pool: pool, purpose: "Zyxorderpurpose")
      contract = create_contract(reservation: {order: order})
      expect_found("zyxorderpurpose", contract)
    end

    it "requires every word to match" do
      borrower = create(:user, firstname: "Zyxfirst", lastname: "Zyxlast")
      contract = create_contract(user: borrower, purpose: "Zyxpurpose")
      expect_found("zyxfirst  zyxpurpose", contract)
      expect_graphql_result(search("zyxfirst nomatchzyx"), {contracts: {items: [], totalCount: 0}})
    end
  end

  it "filters by startDate and endDate" do
    create_contract(created_at: Date.today - 30)
    recent = create_contract(created_at: Date.today - 1)
    result = query(<<~GQL, user.id, pool_id: pool.id)
      { contracts(startDate: "#{Date.today - 5}", endDate: "#{Date.today}") { items { id } totalCount } }
    GQL
    expect_graphql_result(result, {contracts: {items: [{id: recent.id.to_s}], totalCount: 1}})
  end

  it "includes contracts created on the end date" do
    contract = create_contract(created_at: Date.today.to_time + 23 * 3600)
    create_contract(created_at: (Date.today + 1).to_time)
    result = query(<<~GQL, user.id, pool_id: pool.id)
      { contracts(endDate: "#{Date.today}") { items { id } totalCount } }
    GQL
    expect_graphql_result(result, {contracts: {items: [{id: contract.id.to_s}], totalCount: 1}})
  end

  it "returns quantity and maxDuration" do
    contract = create_contract(reservation: {quantity: 2, start_date: "2026-01-05", end_date: "2026-01-09"})
    Sequel::Model.db.transaction do
      db_with_disabled_triggers do
        create(:reservation, user: user, inventory_pool: pool, leihs_model: model, order: nil,
          contract_id: contract.id, status: "signed", quantity: 3,
          start_date: "2026-01-05", end_date: "2026-01-06")
      end
    end
    result = query(<<~GQL, user.id, pool_id: pool.id)
      { contracts { items { quantity maxDuration } } }
    GQL
    expect_graphql_result(result, {contracts: {items: [{quantity: 5, maxDuration: 5}]}})
  end

  it "paginates" do
    3.times { create_contract }
    result = query(<<~GQL, user.id, pool_id: pool.id)
      { contracts(page: 1, perPage: 2) { items { id } totalCount } }
    GQL
    expect(result[:errors]).to be_nil
    expect(result.dig(:data, :contracts, :items).size).to eq(2)
    expect(result.dig(:data, :contracts, :totalCount)).to eq(3)
  end

  it "orders by createdAt descending" do
    older = create_contract(created_at: Date.today - 2)
    newer = create_contract(created_at: Date.today - 1)
    result = query(<<~GQL, user.id, pool_id: pool.id)
      { contracts { items { id } totalCount } }
    GQL
    expect_graphql_result(result, {
      contracts: {items: [{id: newer.id.to_s}, {id: older.id.to_s}], totalCount: 2}
    })
  end

  it "returns reservations on contract" do
    contract = create_contract
    reservation = Reservation.where(contract_id: contract.id).first
    result = query(<<~GQL, user.id, pool_id: pool.id)
      { contracts { items { reservations { id model { id name } } } totalCount } }
    GQL
    expect_graphql_result(result, {
      contracts: {
        items: [{
          reservations: [{
            id: reservation.id.to_s,
            model: {id: model.id.to_s, name: model.product}
          }]
        }],
        totalCount: 1
      }
    })
  end

  context "verification" do
    let(:group_manager) { create(:user) }
    let(:group_user) { create(:user) }
    let(:group) { create(:entitlement_group, inventory_pool: pool, is_verification_required: true) }
    let!(:none_required) { create_contract }
    let!(:user_only) { create_contract(user: group_user, reservation: {leihs_model: create(:leihs_model)}) }
    let!(:user_and_model) { create_contract(user: group_user) }

    before do
      grant_pool_access(group_manager, pool, role: "group_manager")
      create(:entitlement_groups_direct_user, user: group_user, entitlement_group: group)
      create(:entitlement, leihs_model: model, entitlement_group: group)
    end

    def contract_ids(as:, verification: nil)
      args = verification ? "(verification: [#{verification.join(", ")}])" : ""
      result = query("{ contracts#{args} { items { id } } }", as.id, pool_id: pool.id)
      expect(result[:errors]).to be_nil
      result.dig(:data, :contracts, :items).map { |c| c[:id] }
    end

    def ids(*contracts) = contracts.map { |c| c.id.to_s }

    it "flags contracts to be verified" do
      result = query("{ contracts { items { id toBeVerified } } }", user.id, pool_id: pool.id)
      expect(result.dig(:data, :contracts, :items)).to match_array([
        {id: none_required.id.to_s, toBeVerified: false},
        {id: user_only.id.to_s, toBeVerified: false},
        {id: user_and_model.id.to_s, toBeVerified: true}
      ])
    end

    it "filters by levels as lending manager" do
      expect(contract_ids(as: user)).to match_array(ids(none_required, user_only, user_and_model))
      expect(contract_ids(as: user, verification: %w[USER_AND_MODEL])).to eq(ids(user_and_model))
      expect(contract_ids(as: user, verification: %w[NONE_REQUIRED USER]))
        .to match_array(ids(none_required, user_only))
    end

    it "returns only contracts of users to verify as group manager" do
      expect(contract_ids(as: group_manager)).to match_array(ids(user_only, user_and_model))
      expect(contract_ids(as: group_manager, verification: %w[NONE_REQUIRED])).to be_empty
    end

    it "still gets any contract of the pool by id as group manager" do
      result = query("{ contract(id: \"#{none_required.id}\") { id } }",
        group_manager.id, pool_id: pool.id)
      expect_graphql_result(result, {contract: {id: none_required.id.to_s}})
    end
  end

  it "returns user on contract" do
    create_contract
    result = query(<<~GQL, user.id, pool_id: pool.id)
      { contracts { items { user { id email } } totalCount } }
    GQL
    expect_graphql_result(result, {
      contracts: {items: [{user: {id: user.id.to_s, email: user.email}}], totalCount: 1}
    })
  end

  describe "delegatedUser" do
    def query_delegated_user
      query(<<~GQL, user.id, pool_id: pool.id)
        { contracts { items { user { id } delegatedUser { id } } } }
      GQL
    end

    it "returns the reservations' delegated user, not the contract user" do
      delegator = create(:user)
      delegation = create(:user, delegator_user_id: delegator.id)
      grant_pool_access(delegation, pool)
      create_contract(user: delegation, delegated_user: delegator)

      expect_graphql_result(query_delegated_user, {
        contracts: {
          items: [{user: {id: delegation.id.to_s}, delegatedUser: {id: delegator.id.to_s}}]
        }
      })
    end

    it "is null for a normal user" do
      create_contract
      expect_graphql_result(query_delegated_user, {
        contracts: {items: [{user: {id: user.id.to_s}, delegatedUser: nil}]}
      })
    end
  end

  describe "contract by id" do
    def contract_by_id(id)
      query(<<~GQL, user.id, pool_id: pool.id)
        { contract(id: "#{id}") { id reservations { id model { id } } } }
      GQL
    end

    it "returns the contract with its reservations" do
      contract = create_contract
      reservation = Reservation.where(contract_id: contract.id).first
      expect_graphql_result(contract_by_id(contract.id), {
        contract: {
          id: contract.id.to_s,
          reservations: [{id: reservation.id.to_s, model: {id: model.id.to_s}}]
        }
      })
    end

    it "returns 404 for another pool's contract" do
      other_pool = create(:inventory_pool)
      other = Sequel::Model.db.transaction do
        db_with_disabled_triggers do
          create(:contract, user: user, inventory_pool: other_pool, state: "open")
        end
      end
      expect_graphql_error(contract_by_id(other.id), status: 404)
    end

    it "returns 404 for an unknown id" do
      expect_graphql_error(contract_by_id(SecureRandom.uuid), status: 404)
    end
  end
end
