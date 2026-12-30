require "features_helper"
require_relative "../shared/common"

feature "Edit order" do
  let(:pool) { create(:inventory_pool) }
  let(:manager) { FactoryBot.create(:user, language_locale: "en-GB") }
  let(:borrower) { FactoryBot.create(:user, firstname: "Ernst", lastname: "Einmalig") }
  let(:camera) { lendable_model("Kamera") }
  let(:tripod) { lendable_model("Stativ") }
  let(:next_monday) { Date.today.next_occurring(:monday) }
  let(:order) do
    create(:order, user: borrower, inventory_pool: pool,
      state: "submitted", purpose: "Semester project")
  end

  before do
    grant_pool_access(manager, pool)
    grant_pool_access(borrower, pool)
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

  def lendable_model(product)
    create(:leihs_model, product: product).tap do |m|
      create(:item, leihs_model: m, inventory_pool: pool, owner: pool)
    end
  end

  def create_reservation(model, start_date: next_monday, end_date: next_monday + 4)
    create(:reservation,
      user: borrower,
      inventory_pool: pool,
      leihs_model: model,
      order: order,
      status: "submitted",
      start_date: start_date.to_s,
      end_date: end_date.to_s)
  end

  def reserve_for_other_user(model, start_date:, end_date:)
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

  def calendar_line_of(dialog, model)
    dialog.find("[data-test-id='calendar-line']", text: model.product)
  end

  def visit_edit_page
    visit "/lending/#{pool.id}/orders/#{order.id}"
    expect(page).to have_css("h1", text: /Edit order\s+Ernst Einmalig/)
  end

  def line_of(model)
    find("[data-test-id='reservation-line']", text: model.product)
  end

  def date_range_text(start_date, end_date)
    fmt = "%A %d/%m/%Y"
    return start_date.strftime(fmt) if start_date == end_date
    "#{start_date.strftime(fmt)} – #{end_date.strftime(fmt)}"
  end

  def calendar_dialog
    find("[data-test-id='calendar-dialog']").tap do |dialog|
      expect(dialog).not_to have_css("[aria-busy='true']")
    end
  end

  # The grid is six ISO weeks of the month it opened on. A later day can sit on
  # the next page; step forward until it is shown. Click the start day before
  # advancing so the in-progress range anchor stays put.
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
    # wait for the first click to commit before extending the range
    dialog.find("[data-test-id='calendar-start-date']") { |el|
      el.value == form_date(start_date)
    }
    reveal_day(dialog, end_date).click
    dialog.find("[data-test-id='calendar-end-date']") { |el|
      el.value == form_date(end_date)
    }
  end

  def reservations_of(model)
    Reservation.where(order_id: order.id, model_id: model.id).all
  end

  def open_purpose_dialog
    find("[data-test-id='edit-order-purpose']").click
    find("[data-test-id='order-purpose-dialog']")
  end

  def search_model(term)
    find("[data-test-id='new-reservation-term']").set(term)
  end

  def model_search_item(product)
    find("[data-test-id='model-search-item']", text: /\AM\s+#{product}\n/)
  end

  def expect_add_form_dates(from, to)
    expect(page).to have_css("[data-test-id='new-reservation-start-date']") { |el| el.value == form_date(from) }
    expect(page).to have_css("[data-test-id='new-reservation-end-date']") { |el| el.value == form_date(to) }
  end

  def form_date(date)
    date.strftime("%d/%m/%Y")
  end

  # switches to the next month when the date is beyond the shown weeks
  def day_cell(dialog, date)
    selector = "[data-day='#{date}']"
    unless dialog.has_css?(selector, wait: 1)
      dialog.find("[data-test-id='calendar-next-month']").click
    end
    dialog.find(selector)
  end

  # Tooltips ignore the pointer while it is leaving another one, so a single
  # hover may go unnoticed.
  def expect_restriction_tooltip(dialog, date, text)
    icon = day_cell(dialog, date).find("[data-test-id='calendar-restriction']")
    tooltip = "[data-slot='tooltip-content']"
    3.times do
      dialog.find("[data-test-id='calendar-month']").hover
      icon.hover
      break if page.has_css?(tooltip, text: text, wait: 1)
    end
    expect(page).to have_css(tooltip, text: text)
  end

  def delete_line(model)
    line_of(model).find("[data-test-id='line-actions-menu']").click
    find("[data-test-id='delete-line']").click
  end

  def add_image(model, content:, thumbnail_content:)
    image_id = database[:images].insert(
      target_id: model.id, target_type: "Model",
      filename: "image.jpg", content_type: "image/jpeg", content: content
    )
    database[:images].insert(
      target_id: model.id, target_type: "Model", parent_id: image_id, thumbnail: true,
      filename: "image_thumb.jpg", content_type: "image/jpeg", content: thumbnail_content
    )
  end

  scenario "shows the order's lines grouped by date range" do
    2.times { create_reservation(camera) }
    create_reservation(tripod, end_date: next_monday + 1)

    visit_edit_page

    expect(page).to have_content("Semester project")
    expect(page).to have_content(date_range_text(next_monday, next_monday + 4))
    expect(page).to have_content("5 days")
    expect(page).to have_content(date_range_text(next_monday, next_monday + 1))
    expect(page).to have_content("2 days")
    expect(page).to have_css("[data-test-id='reservation-line']", count: 2)
    expect(line_of(camera).find("[data-test-id='line-quantity']")).to have_content(%r{^2$})
    expect(line_of(tripod).find("[data-test-id='line-quantity']")).to have_content(%r{^1$})
  end

  scenario "shows the full-size image of a model in a dialog" do
    add_image(camera, content: "RlVMTA==", thumbnail_content: "VEhVTUI=")
    create_reservation(camera)

    visit_edit_page
    thumbnail = line_of(camera).find("[data-test-id='inventory-image'] img")
    expect(thumbnail[:src]).to eq("data:image/jpeg;base64,VEhVTUI=")
    thumbnail.click

    within find("[data-test-id='inventory-image-dialog']") do
      expect(page).to have_content("Kamera")
      expect(page).to have_css("img[src='data:image/jpeg;base64,RlVMTA==']")
    end
  end

  scenario "shows a single date for a one-day range" do
    create_reservation(camera, start_date: next_monday + 2, end_date: next_monday + 2)

    visit_edit_page

    expect(page).to have_content(date_range_text(next_monday + 2, next_monday + 2))
    expect(page).not_to have_content("–")
    expect(page).to have_content("1 day")
  end

  scenario "changes dates and quantity of a single line" do
    create_reservation(camera)
    create_reservation(tripod)

    visit_edit_page
    line_of(camera).find("[data-test-id='edit-line']").click

    dialog = calendar_dialog
    expect(dialog).to have_content("Edit reservation")
    expect(dialog).to have_content("Ernst Einmalig")
    expect(dialog).to have_css("[data-test-id='calendar-day-quantity']", minimum: 1)
    expect(dialog.find("[data-test-id='calendar-line']")).to have_content(camera.product)

    pick_range(dialog, next_monday + 1, next_monday + 3)
    expect(dialog.find("[data-test-id='calendar-start-date']").value)
      .to eq((next_monday + 1).strftime("%d/%m/%Y"))
    expect(dialog.find("[data-test-id='calendar-end-date']").value)
      .to eq((next_monday + 3).strftime("%d/%m/%Y"))
    dialog.find("[data-test-id='calendar-quantity']").send_keys(:up)
    dialog.find("[data-test-id='calendar-save']").click

    expect(page).not_to have_css("[data-test-id='calendar-dialog']")
    expect(page).to have_content(date_range_text(next_monday + 1, next_monday + 3))
    expect(line_of(camera).find("[data-test-id='line-quantity']")).to have_content(%r{^2$})

    cameras = reservations_of(camera)
    expect(cameras.size).to eq(2)
    expect(cameras.map(&:start_date)).to all(eq(next_monday + 1))
    expect(cameras.map(&:end_date)).to all(eq(next_monday + 3))
    expect(cameras.map(&:status)).to all(eq("submitted"))

    tripods = reservations_of(tripod)
    expect(tripods.size).to eq(1)
    expect(tripods.first.start_date).to eq(next_monday)
  end

  scenario "changes the dates of the selected lines, keeping their quantities" do
    2.times { create_reservation(camera) }
    create_reservation(tripod)

    visit_edit_page
    find("[data-test-id='select-range']").click
    expect(find("[data-test-id='edit-selection']")).to have_content("2")
    find("[data-test-id='edit-selection']").click

    dialog = calendar_dialog
    expect(dialog).to have_css("[data-test-id='calendar-line']", count: 2)
    expect(dialog).not_to have_css("[data-test-id='calendar-quantity']")
    expect(dialog).to have_css(
      "[data-test-id='calendar-day-available'], [data-test-id='calendar-day-unavailable']",
      minimum: 1
    )

    pick_range(dialog, next_monday + 2, next_monday + 3)
    dialog.find("[data-test-id='calendar-save']").click

    expect(page).not_to have_css("[data-test-id='calendar-dialog']")
    expect(page).to have_content(date_range_text(next_monday + 2, next_monday + 3))
    expect(find("[data-test-id='edit-selection']")).to have_content("2")
    expect(line_of(camera)).to have_css("[data-test-id='select-line'][data-state='checked']")
    expect(line_of(tripod)).to have_css("[data-test-id='select-line'][data-state='checked']")

    [[camera, 2], [tripod, 1]].each do |model, quantity|
      reservations = reservations_of(model)
      expect(reservations.size).to eq(quantity)
      expect(reservations.map(&:start_date)).to all(eq(next_monday + 2))
      expect(reservations.map(&:end_date)).to all(eq(next_monday + 3))
    end
  end

  scenario "shows the total availability incl. other groups and how to fulfil the line from them" do
    create(:item, leihs_model: camera, inventory_pool: pool, owner: pool)
    group = create(:entitlement_group, inventory_pool: pool)
    create(:entitlement, leihs_model: camera, entitlement_group: group, quantity: 1)
    2.times { create_reservation(camera) }
    create_reservation(tripod)

    visit_edit_page

    camera_line = line_of(camera)
    expect(camera_line.find("[data-test-id='line-available-quantity']")).to have_content(/^1$/)
    expect(camera_line.find("[data-test-id='line-total-available-quantity']")).to have_content(/^\(2\)$/)
    expect(camera_line).to have_css("[data-test-id='line-availability-status'][data-status='other-groups']")

    tripod_line = line_of(tripod)
    expect(tripod_line.find("[data-test-id='line-available-quantity']")).to have_content(/^1$/)
    expect(tripod_line).not_to have_css("[data-test-id='line-total-available-quantity']")
    expect(tripod_line).to have_css("[data-test-id='line-availability-status'][data-status='ok']")

    camera_line.find("[data-test-id='line-availability-status']").click
    popover = find("[data-slot='popover-content']")
    expect(popover).to have_content(/Missing\s*1/)
    expect(popover.find("[data-test-id='line-other-groups-info']"))
      .to have_content("Can be fulfilled by taking 1 item from other groups.")
  end

  scenario "merges the selected lines of a model and shows their availability over the picked range" do
    create(:item, leihs_model: camera, inventory_pool: pool, owner: pool)
    create_reservation(camera)
    create_reservation(camera, start_date: next_monday + 7, end_date: next_monday + 8)
    reserve_for_other_user(camera, start_date: next_monday + 10, end_date: next_monday + 11)

    visit_edit_page
    all("[data-test-id='select-range']").each(&:click)
    find("[data-test-id='edit-selection']").click

    dialog = calendar_dialog
    expect(dialog).to have_css("[data-test-id='calendar-line']", count: 1)
    line = dialog.find("[data-test-id='calendar-line']")
    expect(line).to have_content("2×")
    expect(dialog.find("[data-test-id='calendar-quantity']").value).to eq("2")
    expect(line.find("[data-test-id='line-available-quantity']")).to have_content(/^2$/)
    expect(line).to have_css("[data-test-id='line-availability-status'][data-status='ok']")

    pick_range(dialog, next_monday + 10, next_monday + 11)
    expect(line.find("[data-test-id='line-available-quantity']")).to have_content(/^1$/)
    expect(line).to have_css("[data-test-id='line-availability-status'][data-status='unavailable']")

    dialog.find("[data-test-id='calendar-quantity']").send_keys(:down)
    expect(line).to have_content("1×")
    expect(line).to have_css("[data-test-id='line-availability-status'][data-status='ok']")
    dialog.find("[data-test-id='calendar-save']").click

    expect(page).not_to have_css("[data-test-id='calendar-dialog']")
    cameras = reservations_of(camera)
    expect(cameras.size).to eq(1)
    expect(cameras.first.start_date).to eq(next_monday + 10)
    expect(cameras.first.end_date).to eq(next_monday + 11)
  end

  scenario "updates the availability of each selected model over the picked range" do
    create_reservation(camera)
    create_reservation(tripod)
    reserve_for_other_user(tripod, start_date: next_monday + 10, end_date: next_monday + 11)

    visit_edit_page
    find("[data-test-id='select-range']").click
    find("[data-test-id='edit-selection']").click

    dialog = calendar_dialog
    expect(dialog).to have_css("[data-test-id='calendar-line']", count: 2)
    [camera, tripod].each do |model|
      line = calendar_line_of(dialog, model)
      expect(line.find("[data-test-id='line-available-quantity']")).to have_content(/^1$/)
      expect(line).to have_css("[data-test-id='line-availability-status'][data-status='ok']")
    end

    pick_range(dialog, next_monday + 10, next_monday + 11)
    camera_line = calendar_line_of(dialog, camera)
    expect(camera_line.find("[data-test-id='line-available-quantity']")).to have_content(/^1$/)
    expect(camera_line).to have_css("[data-test-id='line-availability-status'][data-status='ok']")
    tripod_line = calendar_line_of(dialog, tripod)
    expect(tripod_line.find("[data-test-id='line-available-quantity']")).to have_content(/^0$/)
    expect(tripod_line).to have_css("[data-test-id='line-availability-status'][data-status='unavailable']")
  end

  scenario "cancelling the dialog leaves the reservations untouched" do
    reservation = create_reservation(camera)

    visit_edit_page
    line_of(camera).find("[data-test-id='edit-line']").click

    dialog = calendar_dialog
    pick_range(dialog, next_monday + 1, next_monday + 3)
    within(dialog) { click_on "Cancel" }

    expect(page).not_to have_css("[data-test-id='calendar-dialog']")
    expect(page).to have_content(date_range_text(next_monday, next_monday + 4))
    expect(reservations_of(camera).map(&:id)).to eq([reservation.id])
    expect(reservations_of(camera).first.start_date).to eq(next_monday)
  end

  scenario "a single click picks a one-day range" do
    create_reservation(camera)

    visit_edit_page
    line_of(camera).find("[data-test-id='edit-line']").click

    dialog = calendar_dialog
    day_cell(dialog, next_monday + 1).click
    dialog.find("[data-test-id='calendar-save']").click

    expect(page).not_to have_css("[data-test-id='calendar-dialog']")
    expect(page).to have_content(date_range_text(next_monday + 1, next_monday + 1))
    cameras = reservations_of(camera)
    expect(cameras.map(&:start_date)).to eq([next_monday + 1])
    expect(cameras.map(&:end_date)).to eq([next_monday + 1])
  end

  scenario "types dates into the dialog" do
    create_reservation(camera)

    visit_edit_page
    line_of(camera).find("[data-test-id='edit-line']").click

    dialog = calendar_dialog
    start_input = dialog.find("[data-test-id='calendar-start-date']")
    end_input = dialog.find("[data-test-id='calendar-end-date']")

    # a start after the end moves the end along
    start_input.set(form_date(next_monday + 7))
    start_input.send_keys(:enter)
    dialog.find("[data-test-id='calendar-end-date']") { |el|
      el.value == form_date(next_monday + 7)
    }
    expect(dialog).to have_css("[data-day='#{next_monday + 7}']")

    # days before today are rejected
    start_input.set(form_date(Date.today - 1))
    start_input.send_keys(:enter)
    dialog.find("[data-test-id='calendar-start-date']") { |el|
      el["aria-invalid"] == "true"
    }
    start_input.send_keys(:tab)
    dialog.find("[data-test-id='calendar-start-date']") { |el|
      el.value == form_date(next_monday + 7)
    }

    end_input.set(form_date(next_monday + 9))
    end_input.send_keys(:enter)
    dialog.find("[data-test-id='calendar-save']").click

    expect(page).not_to have_css("[data-test-id='calendar-dialog']")
    expect(page).to have_content(date_range_text(next_monday + 7, next_monday + 9))
    cameras = reservations_of(camera)
    expect(cameras.map(&:start_date)).to eq([next_monday + 7])
    expect(cameras.map(&:end_date)).to eq([next_monday + 9])
  end

  scenario "the quantity field can be cleared, keeping the previous quantity" do
    create_reservation(camera)

    visit_edit_page
    line_of(camera).find("[data-test-id='edit-line']").click

    dialog = calendar_dialog
    quantity = dialog.find("[data-test-id='calendar-quantity']")
    quantity.send_keys(:backspace, :delete)
    expect(quantity.value).to eq("")
    quantity.send_keys(:tab)
    expect(quantity.value).to eq("1")

    quantity.send_keys(:backspace, :delete)
    expect(quantity.value).to eq("")
    dialog.find("[data-test-id='calendar-save']").click

    expect(page).not_to have_css("[data-test-id='calendar-dialog']")
    expect(line_of(camera).find("[data-test-id='line-quantity']")).to have_content(%r{^1$})
    expect(reservations_of(camera).size).to eq(1)
  end

  scenario "explains restrictions of the calendar days in tooltips" do
    create(:holiday, inventory_pool: pool, name: "Knabenschiessen",
      start_date: (next_monday + 2).to_s, end_date: (next_monday + 2).to_s)
    create_reservation(camera)

    visit_edit_page
    line_of(camera).find("[data-test-id='edit-line']").click

    dialog = calendar_dialog
    expect_restriction_tooltip(dialog, next_monday + 2, "Knabenschiessen")
    expect_restriction_tooltip(dialog, next_monday + 5, "Closed on Saturday")
  end

  scenario "marks a start date on a closed day as not available" do
    # mid-month monday: monday + 7 stays within the calendar grid
    monday = Date.today.next_month.beginning_of_month.next_occurring(:monday) + 7
    create_reservation(camera, start_date: monday, end_date: monday + 4)

    visit_edit_page
    line_of(camera).find("[data-test-id='edit-line']").click

    dialog = calendar_dialog
    pick_range(dialog, monday + 1, monday + 2)
    expect(day_cell(dialog, monday + 1)[:class]).to include("bg-lime-200")

    pick_range(dialog, monday + 5, monday + 7)
    expect(day_cell(dialog, monday + 5)[:class]).to include("bg-red-100")
    expect(day_cell(dialog, monday + 6)[:class]).to include("bg-lime-200")
    expect(day_cell(dialog, monday + 7)[:class]).to include("bg-lime-200")
  end

  scenario "edits the purpose" do
    visit_edit_page
    dialog = open_purpose_dialog
    expect(dialog.find("[data-test-id='order-purpose']").value).to eq("Semester project")

    dialog.find("[data-test-id='order-purpose']").set("Exhibition\nin Basel")
    dialog.find("[data-test-id='order-purpose-submit']").click

    expect(page).not_to have_css("[data-test-id='order-purpose-dialog']")
    expect(page).to have_content("Exhibition\nin Basel")
    expect(Order[order.id].purpose).to eq("Exhibition\nin Basel")
  end

  scenario "requires a purpose" do
    visit_edit_page
    dialog = open_purpose_dialog

    dialog.find("[data-test-id='order-purpose']").set("   ")
    dialog.find("[data-test-id='order-purpose-submit']").click

    expect(dialog).to have_content("Specification of a purpose is required")
    expect(page).to have_css("[data-test-id='order-purpose-dialog']")
    expect(Order[order.id].purpose).to eq("Semester project")
  end

  scenario "cancelling the purpose dialog leaves the purpose untouched" do
    visit_edit_page
    dialog = open_purpose_dialog

    dialog.find("[data-test-id='order-purpose']").set("Something else")
    within(dialog) { click_on "Cancel" }

    expect(page).not_to have_css("[data-test-id='order-purpose-dialog']")
    expect(page).to have_content("Semester project")
    expect(Order[order.id].purpose).to eq("Semester project")
  end

  scenario "adds a model found by the search field" do
    create_reservation(tripod)
    camera

    visit_edit_page
    search_model("Kamera")
    model_search_item("Kamera").click

    expect(page).to have_content("Kamera added")
    expect(page).to have_content(date_range_text(next_monday, next_monday + 4))
    expect(line_of(camera).find("[data-test-id='line-quantity']")).to have_content(%r{^1$})
    expect(find("[data-test-id='new-reservation-term']").value).to eq("")

    cameras = reservations_of(camera)
    expect(cameras.size).to eq(1)
    expect(cameras.first.start_date).to eq(next_monday)
    expect(cameras.first.end_date).to eq(next_monday + 4)
    expect(cameras.first.status).to eq("submitted")
    expect(cameras.first.user_id).to eq(borrower.id)
  end

  scenario "adds a template found by the search field" do
    create_reservation(tripod)
    template = create(:template, name: "Kamera-Set", inventory_pool: pool)
    ModelLink.create(model_group_id: template.id, model_id: camera.id, quantity: 2)

    visit_edit_page
    search_model("Kamera-Set")
    find("[data-test-id='model-search-item']", text: "Kamera-Set").click

    expect(page).to have_content("Kamera-Set added")
    expect(line_of(camera).find("[data-test-id='line-quantity']")).to have_content(%r{^2$})
    expect(find("[data-test-id='new-reservation-term']").value).to eq("")
    expect(line_of(camera)).to have_css("[data-test-id='select-line'][data-state='checked']")
    expect(line_of(tripod)).to have_css("[data-test-id='select-line'][data-state='unchecked']")

    cameras = reservations_of(camera)
    expect(cameras.size).to eq(2)
    expect(cameras).to all(have_attributes(start_date: next_monday,
      end_date: next_monday + 4, status: "submitted", user_id: borrower.id))
  end

  scenario "adding a template to an existing line tells what was there before" do
    create_reservation(camera)
    create_reservation(tripod)
    template = create(:template, name: "Kamera-Set", inventory_pool: pool)
    ModelLink.create(model_group_id: template.id, model_id: camera.id, quantity: 2)

    visit_edit_page
    search_model("Kamera-Set")
    find("[data-test-id='model-search-item']", text: "Kamera-Set").click

    expect(find("[data-test-id='post-add']")).to have_content(
      "The marked model was already in the order, its quantity was increased by 2"
    )
    expect(line_of(camera)).to have_css("[data-test-id='merged-into-existing']",
      text: "1 was already in the order")
    expect(line_of(tripod)).not_to have_css("[data-test-id='merged-into-existing']")
    expect(line_of(camera).find("[data-test-id='line-quantity']")).to have_content(%r{^3$})
    expect(line_of(camera)).to have_css("[data-test-id='select-line'][data-state='checked']")
    expect(line_of(tripod)).to have_css("[data-test-id='select-line'][data-state='unchecked']")

    find("[data-test-id='post-add-keep']").click

    expect(page).not_to have_css("[data-test-id='post-add']")
    expect(page).not_to have_css("[data-test-id='merged-into-existing']")
    expect(line_of(camera).find("[data-test-id='line-quantity']")).to have_content(%r{^3$})
    expect(reservations_of(camera).size).to eq(3)
  end

  scenario "undoes a template added to an existing line" do
    create_reservation(camera)
    flash = lendable_model("Blitz")
    template = create(:template, name: "Kamera-Set", inventory_pool: pool)
    ModelLink.create(model_group_id: template.id, model_id: camera.id, quantity: 2)
    ModelLink.create(model_group_id: template.id, model_id: flash.id, quantity: 1)

    visit_edit_page
    search_model("Kamera-Set")
    find("[data-test-id='model-search-item']", text: "Kamera-Set").click
    expect(line_of(camera).find("[data-test-id='line-quantity']")).to have_content(%r{^3$})
    expect(line_of(flash)).to be_present

    find("[data-test-id='post-add-undo']").click

    expect(page).to have_content("Template removed again")
    expect(page).not_to have_css("[data-test-id='post-add']")
    expect(page).to have_css("[data-test-id='reservation-line']", count: 1)
    expect(line_of(camera).find("[data-test-id='line-quantity']")).to have_content(%r{^1$})
    expect(reservations_of(camera).size).to eq(1)
    expect(reservations_of(flash)).to be_empty
  end

  scenario "adding a model of an existing line raises its quantity" do
    create_reservation(camera, start_date: Date.today, end_date: Date.today)

    visit_edit_page
    search_model("Kamera")
    model_search_item("Kamera").click

    expect(line_of(camera).find("[data-test-id='line-quantity']")).to have_content(%r{^2$})
    expect(page).to have_css("[data-test-id='reservation-line']", count: 1)
    expect(reservations_of(camera).size).to eq(2)
  end

  scenario "the add form preselects the first date range of the order" do
    create_reservation(tripod, start_date: next_monday + 7, end_date: next_monday + 8)
    create_reservation(camera)

    visit_edit_page

    expect_add_form_dates(next_monday, next_monday + 4)
  end

  scenario "types and pastes dates into the add form" do
    create_reservation(camera, start_date: Date.today, end_date: Date.today + 1)

    visit_edit_page
    start_input = find("[data-test-id='new-reservation-start-date']")
    end_input = find("[data-test-id='new-reservation-end-date']")
    expect_add_form_dates(Date.today, Date.today + 1)
    expect(page).to have_css("[data-test-id='new-reservation-start-date-relative']", text: "today")

    start_input.click
    expect(page).not_to have_css("[data-test-id='new-reservation-start-date-relative']")
    start_input.set((next_monday + 7).strftime("%-d/%-m/%y"))
    start_input.send_keys(:enter)
    find("[data-test-id='new-reservation-start-date']") { |el|
      el.value == form_date(next_monday + 7)
    }

    end_input.set((next_monday + 8).iso8601)
    end_input.send_keys(:tab)
    find("[data-test-id='new-reservation-start-date']") { |el|
      el.value == form_date(next_monday + 7)
    }
    find("[data-test-id='new-reservation-end-date']") { |el|
      el.value == form_date(next_monday + 8)
    }
    expect(page).not_to have_css("[data-test-id='new-reservation-start-date-relative']")

    end_input.set("31/02/2026")
    end_input.send_keys(:enter)
    find("[data-test-id='new-reservation-end-date']") { |el|
      el["aria-invalid"] == "true"
    }
    end_input.send_keys(:tab)
    find("[data-test-id='new-reservation-end-date']") { |el|
      el.value == form_date(next_monday + 8) && el["aria-invalid"] == "false"
    }
  end

  scenario "the add form follows the first date range when it changes" do
    create_reservation(camera)

    visit_edit_page
    expect_add_form_dates(next_monday, next_monday + 4)

    line_of(camera).find("[data-test-id='edit-line']").click
    dialog = calendar_dialog
    pick_range(dialog, next_monday + 1, next_monday + 3)
    dialog.find("[data-test-id='calendar-save']").click

    expect(page).not_to have_css("[data-test-id='calendar-dialog']")
    expect_add_form_dates(next_monday + 1, next_monday + 3)
  end

  scenario "applies the date range of a group to the add form" do
    create_reservation(camera)
    create_reservation(tripod, start_date: next_monday + 7, end_date: next_monday + 8)
    microphone = lendable_model("Mikrofon")

    visit_edit_page
    first_range, second_range = all("[data-test-id='apply-range']", count: 2)
    expect(first_range).to be_disabled
    expect(second_range).not_to be_disabled

    second_range.click
    expect_add_form_dates(next_monday + 7, next_monday + 8)
    expect(second_range).to be_disabled
    expect(first_range).not_to be_disabled

    search_model("Mikrofon")
    model_search_item("Mikrofon").click
    expect(page).to have_content("Mikrofon added")

    microphones = reservations_of(microphone)
    expect(microphones.map(&:start_date)).to eq([next_monday + 7])
    expect(microphones.map(&:end_date)).to eq([next_monday + 8])
  end

  scenario "offers no date range to apply when the order has a single one" do
    create_reservation(camera)
    create_reservation(tripod)

    visit_edit_page

    expect(page).to have_css("[data-test-id='reservation-line']", count: 2)
    expect(page).not_to have_css("[data-test-id='apply-range']")
  end

  scenario "marks models without available items in the search results" do
    create_reservation(camera)
    tripod

    visit_edit_page
    search_model("Kamera")
    expect(model_search_item("Kamera")).to have_css("[data-test-id='model-search-item-unavailable']")

    search_model("Stativ")
    expect(model_search_item("Stativ")).not_to have_css("[data-test-id='model-search-item-unavailable']")
  end

  scenario "deletes a single line" do
    2.times { create_reservation(camera) }
    create_reservation(tripod)

    visit_edit_page
    delete_line(camera)

    expect(page).to have_css("[data-test-id='reservation-line']", count: 1)
    expect(page).not_to have_css("[data-test-id='reservation-line']", text: camera.product)
    expect(reservations_of(camera)).to be_empty
    expect(reservations_of(tripod).size).to eq(1)
  end

  scenario "prints the selected lines" do
    2.times { create_reservation(camera) }
    create_reservation(tripod)
    visit_edit_page

    line_of(camera).find("[data-test-id='select-line']").click
    find("[data-test-id='selection-actions-menu']").click
    new_tab = window_opened_by { find("[data-test-id='print-selection']").click }
    within_window(new_tab) do
      expect(page).to have_css("h1", text: "Value List")
      expect(page).to have_css("tbody tr", text: "Kamera", count: 1)
      expect(page).to have_css("tbody .quantity", text: "2")
      expect(page).not_to have_content("Stativ")
    end
  end

  scenario "deletes the selected lines" do
    create_reservation(camera)
    create_reservation(tripod)
    other = lendable_model("Mikrofon")
    create_reservation(other, end_date: next_monday + 1)

    visit_edit_page
    line_of(camera).find("[data-test-id='select-line']").click
    line_of(tripod).find("[data-test-id='select-line']").click
    expect(find("[data-test-id='edit-selection']")).to have_content("2")
    find("[data-test-id='selection-actions-menu']").click
    find("[data-test-id='delete-selection']").click

    expect(page).to have_css("[data-test-id='reservation-line']", count: 1)
    expect(line_of(other)).to be_present
    expect(find("[data-test-id='edit-selection']")).to have_content("0")
    expect(reservations_of(camera)).to be_empty
    expect(reservations_of(tripod)).to be_empty
    expect(reservations_of(other).size).to eq(1)
  end

  def expect_delete_blocked(test_id)
    expect(page).to have_css("[data-test-id='#{test_id}'][data-disabled]")
    find("[data-test-id='delete-blocked-info']").hover
    expect(page).to have_content("An order needs at least one reservation")
  end

  scenario "disables deleting all lines of the order" do
    create_reservation(camera)
    create_reservation(tripod)

    visit_edit_page
    find("[data-test-id='select-range']").click
    find("[data-test-id='selection-actions-menu']").click

    expect_delete_blocked("delete-selection")
    expect(page).to have_css("[data-test-id='reservation-line']", count: 2)
    expect(reservations_of(camera).size).to eq(1)
    expect(reservations_of(tripod).size).to eq(1)
  end

  scenario "disables deleting the only line of the order" do
    create_reservation(camera)

    visit_edit_page
    line_of(camera).find("[data-test-id='line-actions-menu']").click

    expect_delete_blocked("delete-line")
    expect(line_of(camera)).to be_present
    expect(reservations_of(camera).size).to eq(1)
  end
end
