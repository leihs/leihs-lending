require "features_helper"
require_relative "../shared/common"

feature "Model timeline" do
  # static id, to revisit the pool after pausing a scenario
  let(:pool) do
    id = "71e11e00-0000-4000-8000-000000000001"
    database[:inventory_pools].insert(attributes_for(:inventory_pool).merge(id: id))
    InventoryPool[id]
  end
  let(:manager) do
    FactoryBot.create(:user, language_locale: "en-GB", email: "manager@example.com")
  end
  let(:model) { create(:leihs_model, product: "Videokamera") }
  let(:today) { Date.today }
  let(:av_services) { create(:entitlement_group, inventory_pool: pool, name: "AV-Services") }
  let(:film) { create(:entitlement_group, inventory_pool: pool, name: "Film") }
  let!(:items) do
    (1..10).map do |n|
      create(:item, leihs_model: model, inventory_pool: pool, owner: pool,
        inventory_code: format("INV%05d", n))
    end
  end

  before do
    grant_pool_access(manager, pool)
    create(:entitlement, leihs_model: model, entitlement_group: av_services, quantity: 2)
    create(:entitlement, leihs_model: model, entitlement_group: film, quantity: 1)
  end

  def grant_pool_access(user, inventory_pool, role: "lending_manager")
    database[:direct_access_rights].insert(
      id: SecureRandom.uuid,
      user_id: user.id,
      inventory_pool_id: inventory_pool.id,
      role: role
    )
  end

  def member(firstname, lastname, group)
    borrower(firstname, lastname).tap do |user|
      create(:entitlement_groups_direct_user, user: user, entitlement_group: group)
    end
  end

  def borrower(firstname, lastname)
    @borrower_count = (@borrower_count || 0) + 1
    create(:user, firstname: firstname, lastname: lastname,
      login: "#{firstname}.#{lastname}".downcase.tr(" ", "-"),
      phone: format("+41 79 555 01 %02d", @borrower_count))
  end

  def reserve(user, status:, start_date:, end_date:, order: nil)
    order_state = (status == "approved") ? "approved" : "submitted"
    create(:reservation,
      user: user,
      inventory_pool: pool,
      leihs_model: model,
      order: order || create(:order, user: user, inventory_pool: pool, state: order_state),
      status: status,
      start_date: start_date.to_s,
      end_date: end_date.to_s)
  end

  def hand_over(user, item:, start_date:, end_date:, status: "signed", returned_date: nil)
    database.transaction do
      db_with_disabled_triggers do
        contract = create(:contract, user: user, inventory_pool: pool,
          state: (status == "closed") ? "closed" : "open")
        create(:reservation,
          user: user,
          inventory_pool: pool,
          leihs_model: model,
          item_id: item.id,
          order: nil,
          contract_id: contract.id,
          status: status,
          start_date: start_date.to_s,
          end_date: end_date.to_s,
          returned_date: returned_date&.to_s)
      end
    end
  end

  def visit_timeline
    visit "/lending/#{pool.id}/models/#{model.id}/timeline"
    expect(page).to have_content("Timeline of model Videokamera")
  end

  def scroll_left
    page.evaluate_script("document.querySelector(\"[data-test-id='timeline-scroll']\").scrollLeft")
  end

  def wait_until(timeout: Capybara.default_max_wait_time)
    deadline = Time.now + timeout
    until yield
      raise "condition not met within #{timeout}s" if Time.now > deadline
      sleep 0.1
    end
  end

  def value_on(row, date)
    row.find("[data-day='#{date}']").text
  end

  def quantity_row(label)
    find("[data-test-id='timeline-group']", text: label)
  end

  def bar_users_of(group_label)
    find("[data-test-id='timeline-group-reservations']", text: group_label)
      .all("[data-test-id='timeline-reservation-user']").map(&:text)
  end

  def bar(name)
    find("[data-test-id='timeline-reservation']", text: name)
  end

  let(:todays) { ["Luca Rossi", "Arta Berisha", "Beatriz Da Silva", "Linh Nguyen", "Selin Yilmaz"] }

  # 10 items: AV-Services entitled to 2, Film to 1, General keeps 7.
  # Allocated in creation order: own groups first, then General, then other
  # groups with quantity left.
  def create_scenario
    hand_over(borrower("Olivia", "Overdue"), item: items[0],
      start_date: today - 20, end_date: today - 8)
    hand_over(member("Otto", "Overdue", av_services), item: items[1],
      start_date: today - 10, end_date: today - 3)
    hand_over(borrower("Ursina", "Caflisch"), item: items[2],
      start_date: today - 2, end_date: today + 3)
    hand_over(borrower("Rita", "Returned"), item: items[3],
      start_date: today - 5, end_date: today - 1, status: "closed", returned_date: today - 1)

    # handed over or to hand over today; same dates for the last three,
    # created against the expected name order
    [["Luca Rossi", 5, items[4]], ["Arta Berisha", 6],
      ["Selin Yilmaz", 7], ["Linh Nguyen", 7], ["Beatriz Da Silva", 7, items[5]]]
      .each do |name, days, item|
        user = borrower(*name.split(" ", 2))
        if item
          hand_over(user, item: item, start_date: today, end_date: today + days)
        else
          reserve(user, status: "approved", start_date: today, end_date: today + days)
        end
      end

    reserve(member("Gregor", "van den AV-Services", av_services), status: "approved",
      start_date: today + 1, end_date: today + 7)
    reserve(member("Gabi", "du Film", film), status: "approved",
      start_date: today + 2, end_date: today + 8)

    # General full: takes AV-Services' free item, nothing overbooked
    reserve(borrower("Simon", "Soft-Overbooking"), status: "submitted",
      start_date: today, end_date: today)
    # all groups full
    reserve(borrower("Paul", "Hard-Overbooking"), status: "submitted",
      start_date: today + 3, end_date: today + 3)
    reserve(borrower("Léa", "Dubois"), status: "submitted",
      start_date: today + 14, end_date: today + 20)
    reserve(borrower("Xaver", "Faraway"), status: "submitted",
      start_date: (today >> 12) + 1, end_date: (today >> 12) + 5)
  end

  scenario "shows quantities per group and the reservations as bars" do
    create_scenario
    sign_in(manager)
    visit_timeline

    expect(page).to have_css("[data-day='#{today - 7}']")
    expect(page).not_to have_css("[data-day='#{today - 8}']")
    # range capped at a year, as Xaver's ends later
    expect(page).to have_css("[data-day='#{today >> 12}']")
    expect(page).not_to have_css("[data-day='#{(today >> 12) + 1}']")
    expect(find("[data-test-id='timeline-later']"))
      .to have_text("1 reservation after #{(today >> 12).strftime("%d/%m/%Y")}")

    av = quantity_row("AV-Services")
    film_row = quantity_row("Film")
    general = quantity_row("General")
    available = find("[data-test-id='timeline-available']")
    values_on = ->(date) { [av, film_row, general, available].map { |row| value_on(row, date) } }

    expect(find("[data-test-id='timeline-borrowable']").text).to eq("Total borrowable: 10")
    expect(find("[data-test-id='timeline-available-total']").text).to eq("10")
    expect(values_on.call(today - 1)).to eq(["", "", "", ""])
    expect(available.find("[data-day='#{today - 1}']")["data-past"]).to eq("true")
    expect(available.find("[data-day='#{today}']")["data-past"]).to eq("false")

    # soft overbooking: Olivia's, Ursina's and today's fill General, so Simon
    # gets AV-Services' item besides Otto's overdue one; nothing overbooked
    expect(values_on.call(today)).to eq(["0", "1", "0", "1"])
    expect(values_on.call(today + 1)).to eq(["0", "1", "0", "1"])
    # hard overbooking: Paul's on top, with all groups full
    expect(values_on.call(today + 3)).to eq(["0", "0", "-1", "-1"])
    expect(values_on.call(today + 4)).to eq(["0", "0", "1", "1"])
    # only the overdue items are still out (blocked for a month)
    expect(values_on.call(today + 9)).to eq(["1", "1", "6", "8"])

    overview_state = ->(date) { find("[data-test-id='timeline-overview'] [data-day='#{date}']")["data-state"] }
    expect(overview_state.call(today + 3)).to eq("overbooked")
    expect(overview_state.call(today + 4)).to be_nil

    # overview: a click beside the frame moves the view there, Home back
    expect(scroll_left).to eq(0)
    strip = find("[data-test-id='timeline-overview'] [role='slider']")
    strip_width = strip.evaluate_script("this.getBoundingClientRect().width")
    strip.click(x: (strip_width / 2) - 10, y: 5)
    wait_until { scroll_left > 0 }
    strip.send_keys(:home)
    wait_until { scroll_left == 0 }

    legend = find("[data-test-id='timeline-legend']")
    expect(legend.all(:xpath, "./span").map(&:text))
      .to eq(["Handed over", "Approved", "Submitted", "Overdue", "Overdue, no longer counted"])

    expect(all("[data-test-id='timeline-group-name']").map(&:text))
      .to eq(["AV-Services", "Film", "General"])
    expect(all("[data-test-id='timeline-group-quota']").map(&:text)).to eq(["2", "1", "7"])
    expect(all("[data-test-id='timeline-group-reservations'] > div:first-child").map(&:text))
      .to eq(["AV-Services", "Film", "General"])

    expect(bar_users_of("AV-Services")).to eq(["Otto Overdue", "Simon Soft-Overbooking", "Gregor van den AV-Services"])
    expect(bar_users_of("Film")).to eq(["Gabi du Film"])
    # same dates: by name
    expect(bar_users_of("General"))
      .to eq(["Olivia Overdue", "Ursina Caflisch", "Luca Rossi", "Arta Berisha",
        "Beatriz Da Silva", "Linh Nguyen", "Selin Yilmaz",
        "Paul Hard-Overbooking", "Léa Dubois"])
    # the date only once per start date
    general_section = find("[data-test-id='timeline-group-reservations']", text: "General")
    expect(general_section.all("[data-test-id='timeline-label-date']", visible: :all).map(&:text))
      .to eq([today - 20, today - 2, today, nil, nil, nil, nil, today + 3, today + 14]
        .map { |date| date ? date.strftime("%d/%m") : "" })

    ["Olivia Overdue", "Otto Overdue"].each.with_index(1) do |name, n|
      expect(bar(name)).to have_text(format("INV%05d", n))
      expect(bar(name)["data-kind"]).to eq("late")
      expect(bar(name)).to have_css("[data-test-id='timeline-reservation-released']")
    end
    expect(bar("Ursina Caflisch")).to have_text("INV00003")
    expect(bar("Ursina Caflisch")["data-kind"]).to eq("signed")
    expect(bar("Ursina Caflisch")).not_to have_css("[data-test-id='timeline-reservation-released']")
    [["Luca Rossi", "INV00005"], ["Beatriz Da Silva", "INV00006"]].each do |name, code|
      expect(bar(name)).to have_text(code)
      expect(bar(name)["data-kind"]).to eq("signed")
    end
    ["Arta Berisha", "Selin Yilmaz", "Linh Nguyen",
      "Gregor van den AV-Services", "Gabi du Film"].each do |name|
      expect(bar(name)["data-kind"]).to eq("approved")
    end
    ["Simon Soft-Overbooking", "Paul Hard-Overbooking", "Léa Dubois"].each do |name|
      expect(bar(name)["data-kind"]).to eq("submitted")
    end

    # soft overbooking: only Simon is not a member of his group
    foreign = "Not a member of AV-Services: uses its free quota"
    expect(bar("Simon Soft-Overbooking")).to have_css("[aria-label='#{foreign}']")
    ["Otto Overdue", "Gregor van den AV-Services"].each do |name|
      expect(bar(name)).not_to have_css("[aria-label='#{foreign}']")
    end
    bar("Simon Soft-Overbooking").find("[data-test-id='timeline-reservation-user']").click
    expect(find("[data-test-id='timeline-reservation-foreign']")).to have_text(foreign)

    expect(page).not_to have_content("Rita Returned")
    expect(page).not_to have_content("Xaver Faraway")
  end

  scenario "packs the bars into lanes in the compact layout" do
    create_scenario
    sign_in(manager)
    visit_timeline

    general = find("[data-test-id='timeline-group-reservations']", text: "General")
    expect(general).to have_css("[data-test-id='timeline-lane']", count: 9)

    find("[data-test-id='timeline-layout-compact']").click
    expect(page).to have_current_path(/layout=compact/)
    # Léa's starts after Ursina's bar and label end
    expect(general).to have_css("[data-test-id='timeline-lane']", maximum: 8)
    expect(general.find("[data-test-id='timeline-lane']", text: "Léa Dubois"))
      .to have_text("Ursina Caflisch")
    expect(general).not_to have_css("[data-test-id='timeline-reservation-label']")

    find("[data-test-id='timeline-layout-list']").click
    expect(page).not_to have_current_path(/layout=/)
    expect(general).to have_css("[data-test-id='timeline-lane']", count: 9)
  end

  scenario "opens the timeline from an order line" do
    lea = borrower("Léa", "Dubois")
    grant_pool_access(lea, pool)
    reservation = reserve(lea, status: "submitted",
      start_date: today + 14, end_date: today + 20)
    second = reserve(lea, status: "submitted",
      start_date: today + 14, end_date: today + 20, order: Order[reservation.order_id])
    reserve(borrower("Ursina", "Caflisch"), status: "approved",
      start_date: today + 1, end_date: today + 3)
    sign_in(manager)

    visit "/lending/#{pool.id}/orders/#{reservation.order_id}"
    find("[data-test-id='reservation-line']", text: "Videokamera")
      .find("[data-test-id='line-actions-menu']").click

    timeline_window = window_opened_by { find("[data-test-id='line-timeline']").click }
    within_window(timeline_window) do
      expect(page).to have_content("Timeline of model Videokamera")
      expect(page).to have_current_path(/highlight=.*#{reservation.id}/)
      expect(page).to have_current_path(/highlight=.*#{second.id}/)
      lea_bars = all("[data-test-id='timeline-reservation']", text: "Léa Dubois", count: 2)
      lea_bars.each do |lea_bar|
        expect(lea_bar["data-kind"]).to eq("submitted")
        expect(lea_bar).to have_css("[data-highlighted='true']")
      end
      expect(bar("Ursina Caflisch")).not_to have_css("[data-highlighted='true']")

      # one label for both, with their quantity
      expect(find("[data-test-id='timeline-reservation-label']", text: "Léa Dubois"))
        .to have_css("[data-test-id='timeline-label-quantity']", text: "2×")

      # no overdue reservations, no overdue entries
      expect(find("[data-test-id='timeline-legend']")).not_to have_text("Overdue")
    end
  end
end
