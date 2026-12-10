require "spec_helper"
require_relative "graphql_helper"

describe "users" do
  let(:requester) { create(:user) }
  let(:pool) { create(:inventory_pool) }

  before { grant_pool_access(requester, pool) }

  def search_users(term, user_id)
    query(<<~GQL, user_id, pool_id: pool.id)
      { users(term: "#{term}") { items { id firstname lastname login badgeId } } }
    GQL
  end

  it "returns users with access to the pool matching the term" do
    match = create(:user, firstname: "Alice", lastname: "Anders")
    grant_pool_access(match, pool)
    result = search_users("Alice", requester.id)
    expect_graphql_result(result, {
      users: {
        items: [{
          id: match.id.to_s,
          firstname: "Alice",
          lastname: "Anders",
          login: match.login,
          badgeId: match.badge_id
        }]
      }
    })
  end

  it "matches by lastname, login or badgeId" do
    lastname_match = create(:user, lastname: "Zephyr")
    grant_pool_access(lastname_match, pool)
    login_match = create(:user, login: "zephyr-login")
    grant_pool_access(login_match, pool)
    badge_match = create(:user, badge_id: "ZEPHYR-1")
    grant_pool_access(badge_match, pool)

    result = search_users("zephyr", requester.id)
    ids = result.dig(:data, :users, :items).map { |u| u[:id] }
    expect(ids).to contain_exactly(
      lastname_match.id.to_s, login_match.id.to_s, badge_match.id.to_s
    )
  end

  it "excludes users without access to the pool" do
    create(:user, firstname: "NoAccess")
    result = search_users("NoAccess", requester.id)
    expect_graphql_result(result, {users: {items: []}})
  end

  it "excludes users with access to a different pool" do
    other_pool = create(:inventory_pool)
    other_pool_user = create(:user, firstname: "Elsewhere")
    grant_pool_access(other_pool_user, other_pool)
    result = search_users("Elsewhere", requester.id)
    expect_graphql_result(result, {users: {items: []}})
  end

  it "excludes deactivated users" do
    grant_pool_access(create(:user, firstname: "Disabled", account_enabled: false), pool)
    result = search_users("Disabled", requester.id)
    expect_graphql_result(result, {users: {items: []}})
  end

  it "orders by lastname, firstname" do
    users = [%w[Bea Zed], %w[Cid Ann], %w[Abe Zed]].map do |first, last|
      create(:user, firstname: first, lastname: last, login: "ordered-#{first}").tap do |u|
        grant_pool_access(u, pool)
      end
    end
    ids = search_users("ordered-", requester.id).dig(:data, :users, :items).map { |u| u[:id] }
    expect(ids).to eq users.values_at(1, 2, 0).map { |u| u.id.to_s }
  end

  it "paginates with page, perPage and totalCount" do
    users = 3.times.map do |i|
      create(:user, lastname: "Many#{i}", login: "many-#{i}").tap { |u| grant_pool_access(u, pool) }
    end
    result = query(<<~GQL, requester.id, pool_id: pool.id)
      { users(term: "many-", page: 2, perPage: 2) { items { id } totalCount } }
    GQL
    expect_graphql_result(result, {users: {items: [{id: users[2].id.to_s}], totalCount: 3}})
  end

  it "returns 20 users per page by default" do
    21.times { |i| grant_pool_access(create(:user, login: "many-#{i}"), pool) }
    result = query(<<~GQL, requester.id, pool_id: pool.id)
      { users(term: "many-") { items { id } totalCount } }
    GQL
    expect(result.dig(:data, :users, :items).size).to eq 20
    expect(result.dig(:data, :users, :totalCount)).to eq 21
  end

  it "returns delegatorUser for a delegation account" do
    delegator = create(:user)
    delegation = create(:user, firstname: "Delegation", delegator_user_id: delegator.id)
    grant_pool_access(delegation, pool)

    result = query(<<~GQL, requester.id, pool_id: pool.id)
      { users(term: "Delegation") { items { id delegatorUser { id firstname lastname } } } }
    GQL
    expect_graphql_result(result, {
      users: {
        items: [{
          id: delegation.id.to_s,
          delegatorUser: {
            id: delegator.id.to_s,
            firstname: delegator.firstname,
            lastname: delegator.lastname
          }
        }]
      }
    })
  end

  describe "delegationMembers" do
    def members_of(user_id)
      result = query(<<~GQL, requester.id, pool_id: pool.id)
        { user(id: "#{user_id}") { delegationMembers { id } } }
      GQL
      result.dig(:data, :user, :delegationMembers).map { |u| u[:id] }
    end

    def add_member(delegation, user)
      database[:delegations_direct_users].insert(
        id: SecureRandom.uuid, delegation_id: delegation.id, user_id: user.id
      )
    end

    let(:delegator) { create(:user, lastname: "Bravo") }
    let(:delegation) { create(:user, delegator_user_id: delegator.id) }

    before { grant_pool_access(delegation, pool) }

    it "returns enabled members incl. delegator, ordered by name" do
      member = create(:user, lastname: "Alpha")
      add_member(delegation, member)
      expect(members_of(delegation.id)).to eq [member.id.to_s, delegator.id.to_s]
    end

    it "excludes disabled members" do
      add_member(delegation, create(:user, account_enabled: false))
      expect(members_of(delegation.id)).to eq [delegator.id.to_s]
    end

    it "is empty for a normal user" do
      expect(members_of(requester.id)).to eq []
    end
  end

  it "returns all pool-accessible users when term is omitted" do
    grant_pool_access(create(:user), pool)
    result = query(<<~GQL, requester.id, pool_id: pool.id)
      { users { items { id } } }
    GQL
    ids = result.dig(:data, :users, :items).map { |u| u[:id] }
    expect(ids).to include(requester.id.to_s)
  end
end
