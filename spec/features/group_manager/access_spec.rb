require "features_helper"
require_relative "../shared/common"

feature "Group manager" do
  let(:pool) { create(:inventory_pool) }
  let(:model) { create(:leihs_model) }
  let(:other_model) { create(:leihs_model) }
  let(:group_manager) { FactoryBot.create(:user, language_locale: "en-GB") }
  let(:next_monday) { Date.today.next_occurring(:monday) }

  let(:no_verify_user) { FactoryBot.create(:user, firstname: "Anna", lastname: "Noverify") }
  let(:user_only_user) { FactoryBot.create(:user, firstname: "Bruno", lastname: "Useronly") }
  let(:verify_user) { FactoryBot.create(:user, firstname: "Clara", lastname: "Toverify") }

  before do
    database[:direct_access_rights].insert(
      id: SecureRandom.uuid, user_id: group_manager.id,
      inventory_pool_id: pool.id, role: "group_manager"
    )

    now = Time.now
    eg = SecureRandom.uuid
    database[:entitlement_groups].insert(
      id: eg, name: "Verify Group", inventory_pool_id: pool.id,
      is_verification_required: true, created_at: now, updated_at: now
    )
    [user_only_user, verify_user].each do |u|
      database[:entitlement_groups_direct_users].insert(
        id: SecureRandom.uuid, user_id: u.id, entitlement_group_id: eg
      )
    end
    database[:entitlements].insert(
      id: SecureRandom.uuid, model_id: model.id, entitlement_group_id: eg, quantity: 1
    )
  end

  def create_order(target_user:, leihs_model: model, state: "submitted")
    order = create(:order, user: target_user, inventory_pool: pool, state: state)
    create(:reservation,
      user: target_user,
      inventory_pool: pool,
      leihs_model: leihs_model,
      order: order,
      status: state,
      start_date: next_monday.to_s,
      end_date: (next_monday + 7).to_s)
    order
  end

  def create_contract(target_user:)
    database.transaction do
      db_with_disabled_triggers do
        contract = create(:contract, user: target_user, inventory_pool: pool, state: "open")
        create(:reservation,
          user: target_user,
          inventory_pool: pool,
          leihs_model: model,
          order: nil,
          contract_id: contract.id,
          status: "signed")
        contract
      end
    end
  end

  scenario "lands on orders without daily view and visits" do
    sign_in(group_manager)
    click_on pool.name

    expect(page).to have_current_path(%r{/lending/#{pool.id}/orders})
    expect(page).to have_link("Orders")
    expect(page).to have_link("Contracts")
    expect(page).not_to have_link("Daily view")
    expect(page).not_to have_link("Visits")

    visit "/lending/#{pool.id}/visits"
    expect(page).to have_current_path(%r{/lending/#{pool.id}/orders})
  end

  scenario "sees orders to be verified by default, all of verifiable users on demand" do
    create_order(target_user: no_verify_user)
    create_order(target_user: user_only_user, leihs_model: other_model)
    create_order(target_user: verify_user)

    sign_in(group_manager)
    click_on pool.name

    expect(page).to have_content("Clara Toverify")
    expect(page).to have_button("Verify + Approve")
    expect(page).not_to have_content("Bruno Useronly")
    expect(page).not_to have_content("Anna Noverify")

    find("[name='verification']").click
    expect(page).not_to have_css("[data-test-id='NONE_REQUIRED']")
    find("[data-test-id='USER']").click
    expect(page).to have_content("Clara Toverify")
    expect(page).to have_content("Bruno Useronly")
    expect(page).not_to have_content("Anna Noverify")
  end

  scenario "cannot hand over approved orders" do
    create_order(target_user: verify_user, state: "approved")

    sign_in(group_manager)
    click_on pool.name

    expect(page).to have_content("Clara Toverify")
    expect(find("[data-test-id='edit-approved-order']")).to be_disabled
    expect(page).not_to have_button("Hand over")
  end

  scenario "cannot take back contracts" do
    create_contract(target_user: verify_user)

    sign_in(group_manager)
    click_on pool.name
    click_on "Contracts"

    expect(page).to have_content("Clara Toverify")
    expect(page).to have_link("Contract")
    expect(page).not_to have_css("[data-test-id='take-back']")
  end
end
