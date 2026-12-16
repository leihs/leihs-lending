require "features_helper"
require_relative "../shared/common"

feature "Contracts list" do
  let(:pool) { create(:inventory_pool) }
  let(:model) { create(:leihs_model) }
  let(:manager) { FactoryBot.create(:user, language_locale: "en-GB") }
  let(:next_monday) { Date.today.next_occurring(:monday) }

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

  def create_contract(target_user: manager, state: "open", lines: [{}], **attrs)
    database.transaction do
      db_with_disabled_triggers do
        contract = create(:contract, user: target_user, inventory_pool: pool, state: state, **attrs)
        lines.each do |line|
          start_date = line[:start_date] || next_monday
          create(:reservation,
            user: target_user,
            inventory_pool: pool,
            leihs_model: model,
            order: nil,
            contract_id: contract.id,
            status: (state == "closed") ? "closed" : "signed",
            quantity: line[:quantity] || 1,
            start_date: start_date.to_s,
            end_date: (line[:end_date] || start_date + 7).to_s)
        end
        contract
      end
    end
  end

  scenario "shows table headers" do
    create_contract
    click_on "Contracts"
    expect(page).to have_content("Name")
    expect(page).to have_content("Date")
    expect(page).to have_content("Items")
    expect(page).to have_content("Duration")
    expect(page).to have_content("Contract No.")
    expect(page).to have_content("Status")
  end

  scenario "shows empty state when there are no contracts" do
    click_on "Contracts"
    expect(page).to have_content("No contracts found")
  end

  scenario "shows correct data in all cells of a signed contract row" do
    borrower = FactoryBot.create(:user, firstname: "Sigrid", lastname: "Signiert")
    create_contract(target_user: borrower, state: "open", compact_id: "79MDR",
      lines: [{start_date: next_monday, end_date: next_monday + 2, quantity: 1},
        {start_date: next_monday, end_date: next_monday + 7, quantity: 2}])

    click_on "Contracts"

    within(find("tbody tr", text: "Sigrid Signiert")) do
      expect(page).to have_content(Date.today.strftime("%d/%m/%Y"))
      expect(find("[data-test-id='contract-items-popover-trigger']")).to have_text("3", exact: true)
      expect(find("[data-test-id='contract-duration']")).to have_text("8 days", exact: true)
      expect(page).to have_content("79MDR")
      expect(page).to have_content("Signed")
      expect(page).to have_button("Take back")
    end
  end

  scenario "shows correct data in all cells of a closed contract row" do
    borrower = FactoryBot.create(:user, firstname: "Gustav", lastname: "Geschlossen")
    contract = create_contract(target_user: borrower, state: "closed", compact_id: "3KWM",
      lines: [{start_date: next_monday, end_date: next_monday + 4, quantity: 2}])

    click_on "Contracts"

    within(find("tbody tr", text: "Gustav Geschlossen")) do
      expect(page).to have_content(Date.today.strftime("%d/%m/%Y"))
      expect(find("[data-test-id='contract-items-popover-trigger']")).to have_text("2", exact: true)
      expect(find("[data-test-id='contract-duration']")).to have_text("5 days", exact: true)
      expect(page).to have_content("3KWM")
      expect(page).to have_content("Closed")
      expect(page).not_to have_button("Take back")
      expect(page).to have_link("Contract",
        href: "/lending/#{pool.id}/contracts/#{contract.id}")
    end
  end

  scenario "shows yesterday's contract with relative label" do
    borrower = FactoryBot.create(:user, firstname: "Yvonne", lastname: "Gestrig")
    create_contract(target_user: borrower, created_at: Time.now - 1.day)

    click_on "Contracts"

    within(find("tbody tr", text: "Yvonne Gestrig")) do
      expect(page).to have_content("#{(Date.today - 1).strftime("%d/%m/%Y")} (yesterday)")
    end
  end

  scenario "action menu of a signed contract links to the contract" do
    borrower = FactoryBot.create(:user, firstname: "Sigrid", lastname: "Signiert")
    contract = create_contract(target_user: borrower, state: "open")

    click_on "Contracts"

    find("tbody tr", text: "Sigrid Signiert")
      .find("[data-test-id='contract-actions-menu']").click

    link = find("[role='menu'] [data-test-id='show-contract']")
    expect(link[:href]).to end_with("/lending/#{pool.id}/contracts/#{contract.id}")
    expect(link[:target]).to eq("_blank")
  end

  {"Value list" => "Value List for Lending Contract No.", "Picking list" => "Picking List"}.each do |item, title|
    scenario "opens the #{item.downcase} in a new tab" do
      borrower = FactoryBot.create(:user, firstname: "Gustav", lastname: "Geschlossen")
      create_contract(target_user: borrower, state: "closed")

      click_on "Contracts"

      find("tbody tr", text: "Gustav Geschlossen")
        .find("[data-test-id='contract-actions-menu']").click
      new_tab = window_opened_by { find("[role='menuitem']", text: item).click }
      within_window(new_tab) do
        expect(page).to have_css("h1", text: title)
        expect(page).to have_content("Gustav Geschlossen")
      end
    end
  end

  scenario "take back shows a not available message" do
    borrower = FactoryBot.create(:user, firstname: "Sigrid", lastname: "Signiert")
    create_contract(target_user: borrower, state: "open")

    click_on "Contracts"

    find("tbody tr", text: "Sigrid Signiert").click_on("Take back")
    expect(page).to have_content("Action not available yet")
  end

  scenario "shows the contract's items in items popover" do
    borrower = FactoryBot.create(:user, firstname: "Ida", lastname: "Inhalt")
    other_model = create(:leihs_model)
    contract = create_contract(target_user: borrower)
    database.transaction do
      db_with_disabled_triggers do
        create(:reservation,
          user: borrower,
          inventory_pool: pool,
          leihs_model: other_model,
          order: nil,
          contract_id: contract.id,
          status: "signed",
          start_date: next_monday.to_s,
          end_date: (next_monday + 7).to_s)
      end
    end

    click_on "Contracts"

    trigger = find("tbody tr", text: "Ida Inhalt")
      .find("[data-test-id='contract-items-popover-trigger']")
    expect(trigger).to have_text("2", exact: true)
    trigger.click

    expect(page).to have_content(
      "#{next_monday.strftime("%d/%m/%Y")} - #{(next_monday + 7).strftime("%d/%m/%Y")} (8 days)"
    )
    expect(page).to have_content(model.product)
    expect(page).to have_content(other_model.product)
  end

  scenario "shows email in user popover" do
    borrower = FactoryBot.create(:user, firstname: "Ernst", lastname: "Einmalig")
    create_contract(target_user: borrower)

    click_on "Contracts"

    find("tbody tr", text: "Ernst Einmalig")
      .find("[data-test-id='contract-user-popover-trigger']").click
    expect(page).to have_content(borrower.email)
  end

  scenario "paginates contracts" do
    11.times { create_contract }

    click_on "Contracts"

    expect(find("[data-test-id='pagination-range']")).to have_content("1-11 of 11 rows")

    find("[data-test-id='pagination-size-button']").click
    within("[data-test-id='pagination-size-dropdown']") do
      click_on "10"
    end

    expect(find("[data-test-id='pagination-range']")).to have_content("1-10 of 11 rows")

    find("[aria-label='Go to next page']").click

    expect(find("[data-test-id='pagination-range']")).to have_content("11-11 of 11 rows")
  end

  scenario "shows skeleton rows and aria-busy during loading" do
    create_contract
    click_on "Contracts"
    expect(page).to have_selector("tbody tr")
    expect(page).not_to have_selector("[aria-busy='true']")

    # Hold the next fetch for 800 ms so the loading state is observable
    page.execute_script(<<~JS)
      const orig = window.fetch;
      window.fetch = (...args) =>
        new Promise(r => setTimeout(() => r(), 800)).then(() => orig(...args));
    JS

    find("[name='state']").click
    find("[data-test-id='OPEN']").click

    expect(page).to have_selector("[aria-busy='true']")
    expect(page).to have_selector("[data-slot='skeleton']")

    expect(page).not_to have_selector("[aria-busy='true']")
    expect(page).not_to have_selector("[data-slot='skeleton']")
  end
end
