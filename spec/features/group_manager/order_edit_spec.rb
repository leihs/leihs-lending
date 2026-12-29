require "features_helper"
require_relative "../shared/common"

feature "Group manager editing an order" do
  let(:pool) { create(:inventory_pool) }
  let(:group_manager) { FactoryBot.create(:user, language_locale: "en-GB") }
  let(:borrower) { FactoryBot.create(:user, firstname: "Ernst", lastname: "Einmalig") }
  let(:camera) { lendable_model("Kamera") }
  let(:tripod) { lendable_model("Stativ") }
  let(:next_monday) { Date.today.next_occurring(:monday) }
  let(:order) do
    create(:order, user: borrower, inventory_pool: pool,
      state: "submitted", purpose: "Semester project")
  end

  before do
    grant_pool_access(group_manager, pool, role: "group_manager")
    grant_pool_access(borrower, pool, role: "customer")
    sign_in(group_manager)
  end

  def grant_pool_access(user, inventory_pool, role:)
    database[:direct_access_rights].insert(
      id: SecureRandom.uuid,
      user_id: user.id,
      inventory_pool_id: inventory_pool.id,
      role: role
    )
  end

  def lendable_model(product)
    create(:leihs_model, product: product).tap do |m|
      create(:item, leihs_model: m, inventory_pool: pool, owner: pool)
    end
  end

  def create_reservation(model)
    create(:reservation,
      user: borrower,
      inventory_pool: pool,
      leihs_model: model,
      order: order,
      status: "submitted",
      start_date: next_monday.to_s,
      end_date: (next_monday + 4).to_s)
  end

  def reserve_for_other_user(model, start_date: next_monday, end_date: next_monday + 4)
    other_user = create(:user)
    create(:reservation,
      user: other_user,
      inventory_pool: pool,
      leihs_model: model,
      order: create(:order, user: other_user, inventory_pool: pool, state: "submitted"),
      status: "submitted",
      start_date: start_date.to_s,
      end_date: end_date.to_s)
  end

  def visit_edit_page
    visit "/lending/#{pool.id}/orders/#{order.id}"
    expect(page).to have_css("h1", text: /Edit order\s+Ernst Einmalig/)
  end

  def line_of(model)
    find("[data-test-id='reservation-line']", text: model.product)
  end

  def model_search_item(product)
    find("[data-test-id='model-search-item']", text: /\AM\s+#{product}\n/)
  end

  def catalog_model(dialog, product)
    dialog.find("[data-test-id='catalog-model']", text: product)
  end

  def expect_tooltip(trigger, text)
    tooltip = "[data-slot='tooltip-content']"
    3.times do
      find("[data-test-id='catalog-dialog'] [data-slot='dialog-title']").hover
      trigger.hover
      break if page.has_css?(tooltip, text: text, wait: 1)
    end
    expect(page).to have_css(tooltip, text: text)
  end

  def calendar_dialog
    find("[data-test-id='calendar-dialog']").tap do |dialog|
      expect(dialog).not_to have_css("[aria-busy='true']")
    end
  end

  def form_date(date)
    date.strftime("%d/%m/%Y")
  end

  # The grid is six ISO weeks of the month it opened on. A later day can sit on
  # the next page; step forward until it is shown.
  def reveal_day(dialog, date)
    selector = "[data-day='#{date}']"
    3.times do
      break if dialog.has_css?(selector, wait: 0)

      shown = dialog.find("[data-test-id='calendar-month']").text.strip
      dialog.find("[data-test-id='calendar-next-month']").click
      dialog.find("[data-test-id='calendar-month']") { |el|
        label = el.text.strip
        !label.empty? && label != shown
      }
      expect(dialog).not_to have_css("[aria-busy='true']")
    end
    dialog.find(selector)
  end

  def pick_range(dialog, start_date, end_date)
    reveal_day(dialog, start_date).click
    dialog.find("[data-test-id='calendar-start-date']") { |el|
      el.value == form_date(start_date)
    }
    reveal_day(dialog, end_date).click
    dialog.find("[data-test-id='calendar-end-date']") { |el|
      el.value == form_date(end_date)
    }
  end

  scenario "cannot pick an unavailable model in the search field" do
    create_reservation(tripod)
    reserve_for_other_user(camera)

    visit_edit_page
    find("[data-test-id='new-reservation-term']").set("Kamera")

    expect(model_search_item("Kamera")).to have_css("[data-test-id='model-search-item-unavailable']")
    expect(page).to have_css("[data-test-id='model-search-item'][data-disabled]", text: "Kamera")
    expect(page).to have_css("[data-test-id='no-overbooking-hint']", text: "Insufficient availability")
  end

  scenario "picks an available model in the search field" do
    create_reservation(tripod)
    camera

    visit_edit_page
    find("[data-test-id='new-reservation-term']").set("Kamera")

    expect(page).not_to have_css("[data-test-id='model-search-item'][data-disabled]")
    expect(page).not_to have_css("[data-test-id='no-overbooking-hint']")
    model_search_item("Kamera").click
    expect(page).to have_content("Kamera added")
  end

  scenario "is offered no templates in the search field" do
    create_reservation(tripod)
    camera
    create(:template, name: "Kamera-Set", inventory_pool: pool)

    visit_edit_page
    find("[data-test-id='new-reservation-term']").set("Kamera")

    expect(model_search_item("Kamera")).to be_present
    expect(page).not_to have_css("[data-test-id='model-search-item']", text: "Kamera-Set")
  end

  scenario "cannot select an unavailable model in the catalog" do
    create_reservation(tripod)
    reserve_for_other_user(camera)
    lendable_model("Blitz")

    visit_edit_page
    find("[data-test-id='add-via-catalog']").click
    dialog = find("[data-test-id='catalog-dialog']")

    expect(catalog_model(dialog, "Blitz"))
      .to have_css("[data-test-id='catalog-model-select']:not([disabled])")
    expect(catalog_model(dialog, "Blitz")).not_to have_css("[data-test-id='no-overbooking-hint']")
    unavailable = catalog_model(dialog, "Kamera")
    expect(unavailable).to have_css("[data-test-id='catalog-model-select'][disabled]")
    expect_tooltip(unavailable.find("[data-test-id='no-overbooking-hint']"),
      "Insufficient availability")
  end

  scenario "cannot move a line into a period without availability, but into a free one" do
    blocked_start = next_monday + 7
    free_start = next_monday + 14
    create_reservation(camera)
    reserve_for_other_user(camera, start_date: blocked_start, end_date: blocked_start + 4)

    visit_edit_page
    line_of(camera).find("[data-test-id='edit-line']").click
    dialog = calendar_dialog

    pick_range(dialog, blocked_start, blocked_start + 4)
    expect(dialog).to have_css("[data-test-id='calendar-save'][disabled]")
    expect(dialog).to have_css("[data-test-id='no-overbooking-hint']", text: "Insufficient availability")

    pick_range(dialog, free_start, free_start + 4)
    expect(dialog).not_to have_css("[data-test-id='no-overbooking-hint']")
    dialog.find("[data-test-id='calendar-save']:not([disabled])").click

    expect(page).not_to have_css("[data-test-id='calendar-dialog']")
    cameras = Reservation.where(order_id: order.id, model_id: camera.id).all
    expect(cameras.map(&:start_date)).to eq([free_start])
    expect(cameras.map(&:end_date)).to eq([free_start + 4])
  end

  scenario "moves a line by a day when the only item is reserved by the line itself" do
    pending "backend GM check still counts the replaced reservations (create before delete)"

    create_reservation(camera)

    visit_edit_page
    line_of(camera).find("[data-test-id='edit-line']").click
    dialog = calendar_dialog

    pick_range(dialog, next_monday + 1, next_monday + 5)
    expect(dialog).not_to have_css("[data-test-id='no-overbooking-hint']")
    dialog.find("[data-test-id='calendar-save']:not([disabled])").click

    expect(page).not_to have_css("[data-test-id='calendar-dialog']")
    cameras = Reservation.where(order_id: order.id, model_id: camera.id).all
    expect(cameras.map(&:start_date)).to eq([next_monday + 1])
    expect(cameras.map(&:end_date)).to eq([next_monday + 5])
  end

  scenario "cannot raise the quantity of a line beyond availability" do
    create_reservation(camera)

    visit_edit_page
    line_of(camera).find("[data-test-id='edit-line']").click
    dialog = calendar_dialog
    enabled_save = "[data-test-id='calendar-save']:not([disabled])"
    disabled_save = "[data-test-id='calendar-save'][disabled]"

    expect(dialog).to have_css(enabled_save)
    expect(dialog).not_to have_css("[data-test-id='no-overbooking-hint']")

    dialog.find("[data-test-id='calendar-quantity']").send_keys(:up)
    expect(dialog).to have_css(disabled_save)
    expect(dialog).to have_css("[data-test-id='no-overbooking-hint']", text: "Insufficient availability")

    dialog.find("[data-test-id='calendar-quantity']").send_keys(:down)
    expect(dialog).to have_css(enabled_save)
    expect(dialog).not_to have_css("[data-test-id='no-overbooking-hint']")
    expect(Reservation.where(order_id: order.id, model_id: camera.id).count).to eq(1)
  end
end
