require "features_helper"
require_relative "../shared/common"

feature "Swap order user" do
  let(:pool) { create(:inventory_pool) }
  let(:manager) { FactoryBot.create(:user, language_locale: "en-GB") }
  let(:borrower) { FactoryBot.create(:user, firstname: "Ernst", lastname: "Einmalig") }
  let(:camera) do
    create(:leihs_model, product: "Kamera").tap do |m|
      create(:item, leihs_model: m, inventory_pool: pool, owner: pool)
    end
  end
  let(:next_monday) { Date.today.next_occurring(:monday) }
  let(:order) do
    create(:order, user: borrower, inventory_pool: pool,
      state: "submitted", purpose: "Semester project")
  end

  before do
    grant_pool_access(manager, pool)
    grant_pool_access(borrower, pool)
    create(:reservation,
      user: borrower,
      inventory_pool: pool,
      leihs_model: camera,
      order: order,
      status: "submitted",
      start_date: next_monday.to_s,
      end_date: (next_monday + 4).to_s)
    sign_in(manager)
  end

  def grant_pool_access(user, inventory_pool, role: "lending_manager")
    database[:direct_access_rights].insert(
      id: SecureRandom.uuid,
      user_id: user.id,
      inventory_pool_id: inventory_pool.id,
      role: role
    )
  end

  def add_member(delegation, user)
    database[:delegations_direct_users].insert(
      id: SecureRandom.uuid, delegation_id: delegation.id, user_id: user.id
    )
  end

  # Opened by keyboard: Radix ignores a click on an option rendered over the trigger
  def choose_member(dialog, name)
    dialog.find("[data-test-id='swap-user-delegated-user']").send_keys(:space)
    find("[role='option']", text: name).click
    expect(page).not_to have_css("[role='listbox']")
    expect(dialog.find("[data-test-id='swap-user-delegated-user']")).to have_content(name)
  end

  def reservations
    Reservation.where(order_id: order.id).all
  end

  def visit_edit_page
    visit "/lending/#{pool.id}/orders/#{order.id}"
    expect(page).to have_css("h1", text: /Edit order\s+Ernst Einmalig/)
  end

  def open_swap_user_dialog
    find("[data-test-id='swap-order-user']").click
    find("[data-test-id='swap-order-user-dialog']")
  end

  def search_user(dialog, term)
    dialog.find("[data-test-id='user-search-term']").set(term)
  end

  def user_search_item(name)
    find("[data-test-id='user-search-item']", text: name)
  end

  scenario "swaps the user of the order" do
    new_user = create(:user, firstname: "Quirin", lastname: "Quast",
      email: "quirin.quast@example.com")
    grant_pool_access(new_user, pool, role: "customer")

    visit_edit_page
    dialog = open_swap_user_dialog
    expect(dialog).to have_content("Ernst Einmalig")

    search_user(dialog, "Quast")
    expect(user_search_item("Quirin Quast")).to have_content("quirin.quast@example.com")
    user_search_item("Quirin Quast").click
    expect(dialog.find("[data-test-id='swap-user-selected']")).to have_content("Quirin Quast")
    expect(dialog.find("[data-test-id='user-search-term']").value).to eq("")
    dialog.find("[data-test-id='swap-order-user-submit']").click

    expect(page).not_to have_css("[data-test-id='swap-order-user-dialog']")
    expect(page).to have_css("h1", text: /Edit order\s+Quirin Quast/)
    expect(Order[order.id].user_id).to eq(new_user.id)
    expect(reservations.map(&:user_id)).to all(eq(new_user.id))
  end

  scenario "swaps the user of the order to a delegation" do
    responsible = create(:user, firstname: "Ruth", lastname: "Rahmen")
    delegation = create(:user, firstname: "Filmklasse", lastname: nil,
      delegator_user_id: responsible.id)
    grant_pool_access(delegation, pool, role: "customer")

    visit_edit_page
    dialog = open_swap_user_dialog
    search_user(dialog, "Filmklasse")
    user_search_item("Filmklasse").click

    expect(dialog.find("[data-test-id='swap-user-delegated-user']")).to have_content("Ruth Rahmen")
    dialog.find("[data-test-id='swap-order-user-submit']").click

    expect(page).not_to have_css("[data-test-id='swap-order-user-dialog']")
    expect(page).to have_css("h1", text: /Edit order\s+Filmklasse/)
    expect(Order[order.id].user_id).to eq(delegation.id)
    expect(reservations.map(&:delegated_user_id)).to all(eq(responsible.id))
  end

  scenario "a delegation with several members requires choosing the contact person" do
    responsible = create(:user, firstname: "Ruth", lastname: "Rahmen")
    member = create(:user, firstname: "Anna", lastname: "Abend")
    delegation = create(:user, firstname: "Filmklasse", lastname: nil,
      delegator_user_id: responsible.id)
    add_member(delegation, member)
    grant_pool_access(delegation, pool, role: "customer")

    visit_edit_page
    dialog = open_swap_user_dialog
    search_user(dialog, "Filmklasse")
    user_search_item("Filmklasse").click

    expect(dialog.find("[data-test-id='swap-user-delegated-user']")).to have_content("Select a member")
    expect(dialog.find("[data-test-id='swap-order-user-submit']")).to be_disabled

    choose_member(dialog, "Anna Abend")
    dialog.find("[data-test-id='swap-order-user-submit']").click

    expect(page).not_to have_css("[data-test-id='swap-order-user-dialog']")
    expect(find("[data-test-id='order-delegated-user']")).to have_content("(Anna Abend)")
    expect(reservations.map(&:delegated_user_id)).to all(eq(member.id))
  end

  scenario "changes only the contact person of the order's delegation" do
    responsible = create(:user, firstname: "Ruth", lastname: "Rahmen")
    member = create(:user, firstname: "Anna", lastname: "Abend")
    delegation = create(:user, firstname: "Filmklasse", lastname: nil,
      delegator_user_id: responsible.id)
    add_member(delegation, member)
    grant_pool_access(delegation, pool, role: "customer")
    delegation_order = create(:order, user: delegation, inventory_pool: pool,
      state: "submitted", purpose: "Film shoot")
    create(:reservation,
      user: delegation,
      delegated_user_id: responsible.id,
      inventory_pool: pool,
      leihs_model: camera,
      order: delegation_order,
      status: "submitted",
      start_date: next_monday.to_s,
      end_date: (next_monday + 4).to_s)

    visit "/lending/#{pool.id}/orders/#{delegation_order.id}"
    expect(page).to have_css("h1", text: /Edit order\s+Filmklasse/)
    expect(find("[data-test-id='order-delegated-user']")).to have_content("(Ruth Rahmen)")

    dialog = open_swap_user_dialog
    expect(dialog.find("[data-test-id='swap-user-current']")).to have_content("Filmklasse (Ruth Rahmen)")
    expect(dialog.find("[data-test-id='swap-user-selected']")).to have_content("Filmklasse")
    expect(dialog).not_to have_content("Already selected")
    expect(dialog.find("[data-test-id='swap-user-delegated-user']")).to have_content("Ruth Rahmen")
    expect(dialog.find("[data-test-id='swap-order-user-submit']")).to be_disabled

    choose_member(dialog, "Anna Abend")
    dialog.find("[data-test-id='swap-order-user-submit']").click

    expect(page).not_to have_css("[data-test-id='swap-order-user-dialog']")
    expect(find("[data-test-id='order-delegated-user']")).to have_content("(Anna Abend)")
    expect(Order[delegation_order.id].user_id).to eq(delegation.id)
    expect(Reservation.where(order_id: delegation_order.id).map(&:delegated_user_id))
      .to all(eq(member.id))
  end

  scenario "finds only users with access to the pool" do
    create(:user, firstname: "Olga", lastname: "Outsider")

    visit_edit_page
    dialog = open_swap_user_dialog
    search_user(dialog, "Outsider")

    expect(page).to have_content("No results")
    expect(page).not_to have_css("[data-test-id='user-search-item']")
  end

  scenario "refuses swapping to the current user" do
    visit_edit_page
    dialog = open_swap_user_dialog
    search_user(dialog, "Einmalig")
    user_search_item("Ernst Einmalig").click

    expect(dialog).to have_content("Already selected")
    expect(dialog.find("[data-test-id='swap-order-user-submit']")).to be_disabled
  end

  scenario "cancelling the dialog leaves the user untouched" do
    new_user = create(:user, firstname: "Quirin", lastname: "Quast")
    grant_pool_access(new_user, pool, role: "customer")

    visit_edit_page
    dialog = open_swap_user_dialog
    search_user(dialog, "Quast")
    user_search_item("Quirin Quast").click
    within(dialog) { click_on "Cancel" }

    expect(page).not_to have_css("[data-test-id='swap-order-user-dialog']")
    expect(page).to have_css("h1", text: /Edit order\s+Ernst Einmalig/)
    expect(Order[order.id].user_id).to eq(borrower.id)
  end
end
