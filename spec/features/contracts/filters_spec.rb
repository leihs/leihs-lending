require "features_helper"
require_relative "../shared/common"

feature "Contracts filters" do
  let(:pool) { create(:inventory_pool) }
  let(:model) { create(:leihs_model) }
  let(:manager) { FactoryBot.create(:user, language_locale: "en-GB") }

  before do
    grant_pool_access(manager, pool)
    sign_in(manager)
    click_on pool.name
  end

  def grant_pool_access(user, inventory_pool, role: "lending_manager")
    database[:direct_access_rights].insert(
      id: SecureRandom.uuid,
      user_id: user.id,
      inventory_pool_id: inventory_pool.id,
      role: role
    )
  end

  def create_contract(target_user:, state: "open", **attrs)
    database.transaction do
      db_with_disabled_triggers do
        contract = create(:contract, user: target_user, inventory_pool: pool, state: state, **attrs)
        create(:reservation,
          user: target_user,
          inventory_pool: pool,
          leihs_model: model,
          order: nil,
          contract_id: contract.id,
          status: (state == "closed") ? "closed" : "signed")
        contract
      end
    end
  end

  scenario "filters contracts by term" do
    user1 = FactoryBot.create(:user, firstname: "Zoltan", lastname: "Uniquesson")
    user2 = FactoryBot.create(:user, firstname: "Jürgen", lastname: "Ohnegleichen")
    create_contract(target_user: user1, compact_id: "AB12C")
    create_contract(target_user: user2, compact_id: "XY98Z")

    click_on "Contracts"
    expect(page).to have_content("Zoltan Uniquesson")
    expect(page).to have_content("Jürgen Ohnegleichen")

    find("input[name='term']").set("Zoltan")
    expect(page).to have_content("Zoltan Uniquesson")
    expect(page).not_to have_content("Jürgen Ohnegleichen")

    find("input[name='term']").set("XY98Z")
    expect(page).not_to have_content("Zoltan Uniquesson")
    expect(page).to have_content("Jürgen Ohnegleichen")
  end

  scenario "filters contracts by state" do
    open_user = FactoryBot.create(:user, firstname: "Anna", lastname: "Offen")
    closed_user = FactoryBot.create(:user, firstname: "Bruno", lastname: "Geschlossen")
    create_contract(target_user: open_user, state: "open")
    create_contract(target_user: closed_user, state: "closed")

    click_on "Contracts"
    expect(page).to have_content("Anna Offen")
    expect(page).to have_content("Bruno Geschlossen")

    find("[name='state']").click
    find("[data-test-id='OPEN']").click
    expect(page).to have_content("Anna Offen")
    expect(page).not_to have_content("Bruno Geschlossen")

    find("[name='state']").click
    find("[data-test-id='CLOSED']").click
    expect(page).not_to have_content("Anna Offen")
    expect(page).to have_content("Bruno Geschlossen")
  end

  scenario "filters contracts by verification requirement" do
    no_verify_user = FactoryBot.create(:user, firstname: "Anna", lastname: "Noverify")
    verify_user = FactoryBot.create(:user, firstname: "Bruno", lastname: "Toverify")
    create_contract(target_user: no_verify_user)
    create_contract(target_user: verify_user)

    now = Time.now
    eg = SecureRandom.uuid
    database[:entitlement_groups].insert(
      id: eg, name: "Verify Group", inventory_pool_id: pool.id,
      is_verification_required: true, created_at: now, updated_at: now
    )
    database[:entitlement_groups_direct_users].insert(
      id: SecureRandom.uuid, user_id: verify_user.id, entitlement_group_id: eg
    )
    database[:entitlements].insert(
      id: SecureRandom.uuid, model_id: model.id, entitlement_group_id: eg, quantity: 1
    )

    click_on "Contracts"
    # lending manager default: no verification required
    expect(page).to have_content("Anna Noverify")
    expect(page).not_to have_content("Bruno Toverify")

    find("[name='verification']").click
    find("[data-test-id='USER_AND_MODEL']").click
    expect(page).to have_content("Anna Noverify")
    expect(page).to have_content("Bruno Toverify")

    find("[data-test-id='NONE_REQUIRED']").click
    find("[data-test-id='USER']").click
    expect(page).not_to have_content("Anna Noverify")
    expect(page).to have_content("Bruno Toverify")
  end

  scenario "filters contracts by date range" do
    base = Date.today.beginning_of_month

    early_user = FactoryBot.create(:user, firstname: "Alice", lastname: "Tooearly")
    mid_user = FactoryBot.create(:user, firstname: "Bob", lastname: "Inrange")
    late_user = FactoryBot.create(:user, firstname: "Carol", lastname: "Toolate")
    create_contract(target_user: early_user, created_at: (base + 7).to_time)
    create_contract(target_user: mid_user, created_at: (base + 13).to_time)
    create_contract(target_user: late_user, created_at: (base + 20).to_time)

    click_on "Contracts"
    expect(page).to have_content("Alice Tooearly")
    expect(page).to have_content("Bob Inrange")
    expect(page).to have_content("Carol Toolate")

    start_date_input = find("[data-test-id='startDate-filter']")
    start_date_input.set((base + 10).strftime("%d/%m/%Y"))
    start_date_input.send_keys(:enter)
    expect(page).not_to have_content("Alice Tooearly")
    expect(page).to have_content("Bob Inrange")
    expect(page).to have_content("Carol Toolate")

    end_date_input = find("[data-test-id='endDate-filter']")
    end_date_input.set((base + 17).strftime("%d/%m/%Y"))
    end_date_input.send_keys(:enter)
    expect(page).not_to have_content("Alice Tooearly")
    expect(page).to have_content("Bob Inrange")
    expect(page).not_to have_content("Carol Toolate")
  end

  scenario "resets all filters" do
    user1 = FactoryBot.create(:user, firstname: "Zoltan", lastname: "Uniquesson")
    user2 = FactoryBot.create(:user, firstname: "Juergen", lastname: "Ohnegleichen")
    create_contract(target_user: user1, compact_id: "AB12C")
    create_contract(target_user: user2, compact_id: "XY98Z")

    click_on "Contracts"

    find("input[name='term']").set("AB12C")
    expect(page).not_to have_content("Juergen Ohnegleichen")

    find("[data-test-id='reset-filters-button']").click

    expect(page).to have_content("Zoltan Uniquesson")
    expect(page).to have_content("Juergen Ohnegleichen")
    expect(find("input[name='term']").value).to eq("")
  end
end
