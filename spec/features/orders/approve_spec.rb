require "features_helper"
require_relative "../shared/common"

feature "Approve order" do
  let(:pool) { create(:inventory_pool) }
  let(:model) { create(:leihs_model) }
  let!(:item) { create(:item, leihs_model: model, inventory_pool: pool, owner: pool) }
  let(:manager) { FactoryBot.create(:user, language_locale: "en-GB") }
  let(:borrower) { FactoryBot.create(:user, firstname: "Ernst", lastname: "Einmalig") }
  let(:next_monday) { Date.today.next_occurring(:monday) }
  let(:signed_in_user) { manager }
  let(:signed_in_role) { "lending_manager" }

  before do
    grant_pool_access(signed_in_user, pool, role: signed_in_role)
    grant_pool_access(borrower, pool)
    sign_in(signed_in_user)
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

  def create_order(target_user: borrower, periods: [[next_monday, next_monday + 7]])
    order = create(:order, user: target_user, inventory_pool: pool, state: "submitted")
    periods.each do |start_date, end_date|
      create(:reservation,
        user: target_user,
        inventory_pool: pool,
        leihs_model: model,
        order: order,
        status: "submitted",
        start_date: start_date.to_s,
        end_date: end_date.to_s)
    end
    order
  end

  # the pool holds a single item, so a competing reservation for the same
  # period makes the order under test unavailable
  def create_competing_order
    other = FactoryBot.create(:user, firstname: "Konkurrenz", lastname: "Kandidat")
    create_order(target_user: other)
  end

  def approve_button_of(name)
    find("tbody tr", text: name).find("[data-test-id='approve-order']")
  end

  def failure_dialog_from_list
    click_on "Orders"
    approve_button_of("Ernst Einmalig").click
    find("[data-test-id='approve-order-dialog']")
  end

  def blockers_alert(dialog)
    dialog.find("[data-test-id='approve-order-blockers']")
  end

  def expect_reasons(dialog, intro, *reasons)
    alert = blockers_alert(dialog)
    expect(alert).to have_content(intro)
    expect(alert).to have_css("li", count: reasons.size)
    expect(alert.all("li").map(&:text)).to eq(reasons)
  end

  scenario "approves a submitted order without a dialog" do
    order = create_order

    click_on "Orders"
    approve_button_of("Ernst Einmalig").click

    expect(page).to have_content("Order approved")
    expect(find("tbody tr", text: "Ernst Einmalig")).to have_content("Hand over")
    expect(Order[order.id].state).to eq("approved")
    expect(Reservation.where(order_id: order.id).map(&:status)).to all(eq("approved"))
  end

  scenario "opens the failure dialog when the order cannot be approved" do
    order = create_order
    create_competing_order

    click_on "Orders"
    approve_button_of("Ernst Einmalig").click

    dialog = find("[data-test-id='approve-order-dialog']")
    expect(dialog).to have_css("[data-slot='dialog-title']", text: "Approve order")
    expect(dialog).to have_content("Ernst Einmalig")
    expect_reasons(dialog, "Do you really want to approve this order?", "Some reserved models are not available")
    expect(dialog).to have_content(model.product)
    expect(dialog).to have_content("Edit order")
    expect(dialog).to have_content("Approve anyway")

    expect(Order[order.id].state).to eq("submitted")
  end

  scenario "approves anyway from the failure dialog" do
    order = create_order
    create_competing_order

    click_on "Orders"
    approve_button_of("Ernst Einmalig").click

    find("[data-test-id='approve-order-comment']").set("Pick up at desk B")
    find("[data-test-id='approve-order-submit']").click

    expect(page).to have_content("Order approved")
    expect(page).not_to have_css("[data-test-id='approve-order-dialog']")
    expect(Order[order.id].state).to eq("approved")
  end

  scenario "cancelling the failure dialog leaves the order submitted" do
    order = create_order
    create_competing_order

    click_on "Orders"
    approve_button_of("Ernst Einmalig").click

    within("[data-test-id='approve-order-dialog']") { click_on "Cancel" }

    expect(page).not_to have_css("[data-test-id='approve-order-dialog']")
    expect(Order[order.id].state).to eq("submitted")
    expect(find("tbody tr", text: "Ernst Einmalig")).to have_content("Approve")
  end

  scenario "opens the order's edit page from the failure dialog" do
    order = create_order
    create_competing_order

    click_on "Orders"
    approve_button_of("Ernst Einmalig").click
    find("[data-test-id='approve-order-edit']").click

    expect(page).to have_current_path("/lending/#{pool.id}/orders/#{order.id}")
    expect(page).to have_content("Edit order")
  end

  scenario "names a suspended user as the reason" do
    create_order
    create(:suspension, user: borrower, inventory_pool: pool)

    expect_reasons(failure_dialog_from_list, "Do you really want to approve this order?", "User is suspended")
  end

  scenario "names a closed pool as the reason" do
    create_order
    create(:holiday, inventory_pool: pool)

    expect_reasons(failure_dialog_from_list, "Do you really want to approve this order?", "The inventory pool is closed on the start or end date")
  end

  scenario "shows a reason that arose while the dialog was open instead of approving anyway" do
    order = create_order
    create(:holiday, inventory_pool: pool)

    dialog = failure_dialog_from_list
    expect_reasons(dialog, "Do you really want to approve this order?", "The inventory pool is closed on the start or end date")
    create_competing_order
    dialog.find("[data-test-id='approve-order-submit']", text: "Approve anyway").click

    expect_reasons(dialog, "Do you really want to approve this order?", "The inventory pool is closed on the start or end date", "Some reserved models are not available")
    expect(Order[order.id].state).to eq("submitted")

    dialog.find("[data-test-id='approve-order-submit']", text: "Approve anyway").click

    expect(page).to have_content("Order approved")
    expect(Order[order.id].state).to eq("approved")
  end

  scenario "lists every reason and approves anyway" do
    order = create_order
    create_competing_order
    create(:suspension, user: borrower, inventory_pool: pool)
    create(:holiday, inventory_pool: pool)

    expect_reasons(failure_dialog_from_list, "Do you really want to approve this order?", "User is suspended", "The inventory pool is closed on the start or end date", "Some reserved models are not available")

    find("[data-test-id='approve-order-submit']").click

    expect(page).to have_content("Order approved")
    expect(Order[order.id].state).to eq("approved")
  end

  scenario "tells that the order is no longer pending when approved meanwhile" do
    order = create_order

    click_on "Orders"
    expect(page).to have_css("tbody tr", text: "Ernst Einmalig")
    Order.where(id: order.id).update(state: "approved")
    Reservation.where(order_id: order.id).update(status: "approved")
    approve_button_of("Ernst Einmalig").click

    dialog = find("[data-test-id='approve-order-dialog']")
    alert = blockers_alert(dialog)
    expect(alert).to have_content("This order is not approvable because it is no longer pending.")
    expect(alert).not_to have_css("li")
    expect(dialog).not_to have_css("[data-test-id='approve-order-submit']")
    expect(dialog).not_to have_css("[data-test-id='approve-order-comment']")
  end

  context "approving with comment on the edit page" do
    def comment_dialog(order)
      visit "/lending/#{pool.id}/orders/#{order.id}"
      find("[data-test-id='approve-order-menu']").click
      find("[data-test-id='approve-order-with-comment']").click
      find("[data-test-id='approve-order-dialog']")
    end

    scenario "approves without warnings when nothing blocks" do
      order = create_order

      dialog = comment_dialog(order)
      expect(dialog).to have_content("Approve order")
      expect(dialog).not_to have_css("[data-test-id='approve-order-blockers']")
      find("[data-test-id='approve-order-comment']").set("Pick up at desk B")
      expect(dialog.find("[data-test-id='approve-order-submit']")).to have_content(/\AApprove\z/)
      dialog.find("[data-test-id='approve-order-submit']").click

      expect(page).to have_content("Order approved")
      expect(Order[order.id].state).to eq("approved")
    end

    scenario "shows the reasons and approves anyway" do
      order = create_order
      create(:suspension, user: borrower, inventory_pool: pool)

      dialog = comment_dialog(order)
      expect_reasons(dialog, "Do you really want to approve this order?", "User is suspended")
      find("[data-test-id='approve-order-comment']").set("Pick up at desk B")
      dialog.find("[data-test-id='approve-order-submit']", text: "Approve anyway").click

      expect(page).to have_content("Order approved")
      expect(Order[order.id].state).to eq("approved")
    end
  end

  context "returning to the list after approving on the edit page" do
    let(:list_path) { "/lending/#{pool.id}/orders?term=Einmalig&size=20" }

    def approve_on_edit_page
      expect(page).to have_content("Edit order")
      find("[data-test-id='approve-order']").click
      expect(page).to have_content("Order approved")
    end

    scenario "returns to the filtered list the edit page was opened from" do
      order = create_order

      visit list_path
      find("tbody tr", text: "Ernst Einmalig").find("[data-test-id='order-actions-menu']").click
      find("[data-test-id='edit-order']").click
      expect(page).to have_current_path("/lending/#{pool.id}/orders/#{order.id}")
      approve_on_edit_page

      expect(page).to have_current_path(list_path)
      expect(Order[order.id].state).to eq("approved")
    end

    scenario "returns to the filtered list when opened from the failure dialog" do
      order = create_order
      create_competing_order

      visit list_path
      approve_button_of("Ernst Einmalig").click
      find("[data-test-id='approve-order-edit']").click
      expect(page).to have_current_path("/lending/#{pool.id}/orders/#{order.id}")
      find("[data-test-id='approve-order']").click
      find("[data-test-id='approve-order-submit']", text: "Approve anyway").click
      expect(page).to have_content("Order approved")

      expect(page).to have_current_path(list_path)
    end

    scenario "returns to the orders list when the edit page was opened directly" do
      order = create_order

      visit "/lending/#{pool.id}/orders/#{order.id}"
      approve_on_edit_page

      expect(page).to have_current_path("/lending/#{pool.id}/orders")
    end

    def visit_edit_page_with_back_to(order, back_to)
      visit "/lending/#{pool.id}/orders/#{order.id}"
      expect(page).to have_content("Edit order")
      page.execute_script(
        "history.replaceState({...history.state, usr: {backTo: arguments[0]}}, '')",
        back_to
      )
      page.refresh
    end

    scenario "follows a return path within the pool" do
      order = create_order

      visit_edit_page_with_back_to(order, list_path)
      approve_on_edit_page

      expect(page).to have_current_path(list_path)
    end

    ["https://example.com/", "//example.com/", "/\\example.com/", "javascript:alert(1)",
      "/lending/#{SecureRandom.uuid}/orders", "/lending/POOL/../../admin/"].each do |back_to|
      scenario "ignores the unsafe return path #{back_to.inspect}" do
        order = create_order

        visit_edit_page_with_back_to(order, back_to.sub("POOL", pool.id))
        approve_on_edit_page

        expect(page).to have_current_path("/lending/#{pool.id}/orders")
      end
    end
  end

  context "as group manager" do
    let(:signed_in_user) { FactoryBot.create(:user, language_locale: "en-GB") }
    let(:signed_in_role) { "group_manager" }

    def failure_dialog_from_edit_page(order)
      visit "/lending/#{pool.id}/orders/#{order.id}"
      find("[data-test-id='approve-order']").click
      find("[data-test-id='approve-order-dialog']")
    end

    scenario "names the reason and cannot approve" do
      order = create_order
      create(:suspension, user: borrower, inventory_pool: pool)

      dialog = failure_dialog_from_edit_page(order)
      expect(dialog).to have_css("[data-slot='dialog-title']", text: "Approve order")
      expect_reasons(dialog, "This order cannot be approved.", "User is suspended")
      expect(dialog).not_to have_content("Do you really want to approve this order?")
      expect(dialog).not_to have_css("[data-test-id='approve-order-submit']")
      expect(dialog).not_to have_css("[data-test-id='approve-order-comment']")

      expect(Order[order.id].state).to eq("submitted")
    end
  end

  context "with reservations in the past" do
    let(:past_period) { [Date.today - 14, Date.today - 7] }

    scenario "shows the expired message without approve anyway when all reservations have ended" do
      order = create_order(periods: [past_period, [Date.today - 3, Date.today - 1]])

      click_on "Orders"
      approve_button_of("Ernst Einmalig").click

      dialog = find("[data-test-id='approve-order-dialog']")
      expect(dialog).to have_css("[data-slot='dialog-title']", text: "Approve order")
      expect(dialog).to have_content(
        "This order is not approvable because all reservations have already ended."
      )
      expect(blockers_alert(dialog)).not_to have_css("li")
      expect(dialog).to have_content("Edit order")
      expect(dialog).not_to have_css("[data-test-id='approve-order-submit']")
      expect(dialog).not_to have_css("[data-test-id='approve-order-comment']")

      expect(Order[order.id].state).to eq("submitted")
    end

    scenario "shows the expired message on the edit page when all reservations have ended" do
      order = create_order(periods: [past_period])

      visit "/lending/#{pool.id}/orders/#{order.id}"
      find("[data-test-id='approve-order']").click

      dialog = find("[data-test-id='approve-order-dialog']")
      expect(dialog).to have_content(
        "This order is not approvable because all reservations have already ended."
      )
      expect(dialog).not_to have_css("[data-test-id='approve-order-submit']")
      expect(Order[order.id].state).to eq("submitted")
    end

    scenario "approves anyway when only some reservations have ended" do
      order = create_order(periods: [past_period, [next_monday, next_monday + 7]])
      create_competing_order

      click_on "Orders"
      approve_button_of("Ernst Einmalig").click

      dialog = find("[data-test-id='approve-order-dialog']")
      expect_reasons(dialog, "Do you really want to approve this order?", "Some reserved models are not available")
      expect(dialog).not_to have_content("all reservations have already ended")
      find("[data-test-id='approve-order-submit']").click

      expect(page).to have_content("Order approved")
      expect(Order[order.id].state).to eq("approved")
      expect(Reservation.where(order_id: order.id).map(&:status)).to all(eq("approved"))
    end
  end
end
