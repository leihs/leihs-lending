require "features_helper"
require_relative "../shared/common"

feature "Order catalog dialog" do
  let(:pool) { create(:inventory_pool) }
  let(:manager) { FactoryBot.create(:user, language_locale: "en-GB") }
  let(:borrower) { FactoryBot.create(:user, firstname: "Ernst", lastname: "Einmalig") }
  let(:camera) { lendable_model("Kamera", 2) }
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

  def lendable_model(product, item_count = 1)
    create(:leihs_model, product: product).tap do |m|
      item_count.times { create(:item, leihs_model: m, inventory_pool: pool, owner: pool) }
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

  def reservations_of(model)
    Reservation.where(order_id: order.id, model_id: model.id).all
  end

  def visit_edit_page
    visit "/lending/#{pool.id}/orders/#{order.id}"
    expect(page).to have_css("h1", text: /Edit order\s+Ernst Einmalig/)
  end

  def line_of(model)
    find("[data-test-id='reservation-line']", text: model.product)
  end

  def open_swap_model_dialog(model)
    line_of(model).find("[data-test-id='line-actions-menu']").click
    find("[data-test-id='swap-line-model']").click
    find("[data-test-id='catalog-dialog']")
  end

  def filter_models(dialog, term)
    dialog.find("[data-test-id='catalog-model-filter']").set(term)
  end

  def show_only_available_models(dialog)
    dialog.find("[data-test-id='catalog-availability-filter']").click
    find("[role='option']", text: "Show only available models").click
  end

  def catalog_model(dialog, product)
    dialog.find("[data-test-id='catalog-model']", text: product)
  end

  scenario "swaps the model of a line, keeping its dates and quantity" do
    2.times { create_reservation(camera) }
    tripod = lendable_model("Stativ", 2)

    visit_edit_page
    dialog = open_swap_model_dialog(camera)
    filter_models(dialog, "Stativ")
    catalog_model(dialog, "Stativ").find("[data-test-id='catalog-model-select']").click

    expect(page).not_to have_css("[data-test-id='catalog-dialog']")
    expect(line_of(tripod).find("[data-test-id='line-quantity']")).to have_content(%r{^2$})
    expect(page).not_to have_css("[data-test-id='reservation-line']", text: "Kamera")

    expect(reservations_of(camera)).to be_empty
    tripods = reservations_of(tripod)
    expect(tripods.size).to eq(2)
    expect(tripods.map(&:start_date)).to all(eq(next_monday))
    expect(tripods.map(&:end_date)).to all(eq(next_monday + 4))
    expect(tripods.map(&:user_id)).to all(eq(borrower.id))
  end

  scenario "the current model of the line can't be selected" do
    create_reservation(camera)

    visit_edit_page
    dialog = open_swap_model_dialog(camera)
    filter_models(dialog, "Kamera")

    expect(catalog_model(dialog, "Kamera").find("[data-test-id='catalog-model-select']")).to be_disabled
  end

  scenario "lists all models, or on demand only those available in the needed quantity" do
    2.times { create_reservation(camera) }
    lendable_model("Stativ", 1)

    visit_edit_page
    dialog = open_swap_model_dialog(camera)
    filter_models(dialog, "Stativ")
    expect(catalog_model(dialog, "Stativ")["data-unavailable"]).to eq("true")

    show_only_available_models(dialog)
    expect(dialog).to have_content("No results")
  end

  scenario "lists the models of the selected category and its descendants" do
    create_reservation(camera)
    audio = create(:category, name: "Audio")
    speakers = create(:category, name: "Lautsprecher")
    lighting = create(:category, name: "Beleuchtung")
    ModelGroupLink.create(parent_id: audio.id, child_id: speakers.id)
    ModelLink.create(model_group_id: speakers.id, model_id: lendable_model("Lautsprecher Box").id)
    ModelLink.create(model_group_id: lighting.id, model_id: lendable_model("Scheinwerfer").id)

    visit_edit_page
    dialog = open_swap_model_dialog(camera)
    tree = dialog.find("[data-test-id='category-tree']")
    expect(tree).not_to have_content("Lautsprecher")

    tree.find("[data-test-id='category']", text: "Audio").click
    expect(catalog_model(dialog, "Lautsprecher Box")).to be_present
    expect(dialog).not_to have_css("[data-test-id='catalog-model']", text: "Scheinwerfer")

    tree.find("[data-test-id='category-toggle']").click
    tree.find("[data-test-id='category']", text: "Lautsprecher").click
    expect(catalog_model(dialog, "Lautsprecher Box")).to be_present
    expect(dialog).not_to have_css("[data-test-id='catalog-model']", text: "Kamera")

    tree.find("[data-test-id='category']", text: "Beleuchtung").click
    expect(catalog_model(dialog, "Scheinwerfer")).to be_present
    expect(dialog).not_to have_css("[data-test-id='catalog-model']", text: "Lautsprecher Box")
  end

  scenario "loads further models on demand" do
    create_reservation(camera)
    (1..25).each { |i| lendable_model(format("Kabel %02d", i)) }

    visit_edit_page
    dialog = open_swap_model_dialog(camera)
    filter_models(dialog, "Kabel")
    expect(dialog).to have_css("[data-test-id='catalog-model']", count: 20)
    expect(dialog.find("[data-test-id='catalog-models-count']")).to have_content("20 of 25 models")

    dialog.find("[data-test-id='catalog-load-more']").click
    expect(dialog).to have_css("[data-test-id='catalog-model']", count: 25)
    expect(catalog_model(dialog, "Kabel 25")).to be_present
    expect(dialog.find("[data-test-id='catalog-models-count']")).to have_content("25 of 25 models")
    expect(dialog).not_to have_css("[data-test-id='catalog-load-more']")

    filter_models(dialog, "Kabel 25")
    expect(dialog).to have_css("[data-test-id='catalog-model']", count: 1)
    expect(dialog).not_to have_css("[data-test-id='catalog-load-more']")
  end

  scenario "loads further available models on demand" do
    2.times { create_reservation(camera) }
    (1..27).each { |i| lendable_model(format("Kabel %02d", i), [2, 4, 6, 8, 10].include?(i) ? 1 : 2) }

    visit_edit_page
    dialog = open_swap_model_dialog(camera)
    filter_models(dialog, "Kabel")
    show_only_available_models(dialog)
    expect(dialog).to have_css("[data-test-id='catalog-model']", count: 20)
    expect(dialog).not_to have_css("[data-test-id='catalog-model'][data-unavailable='true']")
    expect(dialog.find("[data-test-id='catalog-models-count']")).to have_content(/^20 models$/)

    dialog.find("[data-test-id='catalog-load-more']").click
    expect(dialog).to have_css("[data-test-id='catalog-model']", count: 22)
    expect(dialog).not_to have_css("[data-test-id='catalog-model'][data-unavailable='true']")
    expect(dialog.find("[data-test-id='catalog-models-count']")).to have_content(/^22 models$/)
    expect(dialog).not_to have_css("[data-test-id='catalog-load-more']")
  end

  scenario "cancelling the swap leaves the line untouched" do
    create_reservation(camera)
    lendable_model("Stativ")

    visit_edit_page
    dialog = open_swap_model_dialog(camera)
    filter_models(dialog, "Stativ")
    expect(catalog_model(dialog, "Stativ")).to be_present
    within(dialog) { click_on "Cancel" }

    expect(page).not_to have_css("[data-test-id='catalog-dialog']")
    expect(reservations_of(camera).size).to eq(1)
  end

  scenario "adds a model via the catalogue over the add form's dates" do
    create_reservation(camera)
    tripod = lendable_model("Stativ")

    visit_edit_page
    find("[data-test-id='add-via-catalog']").click
    dialog = find("[data-test-id='catalog-dialog']")
    filter_models(dialog, "Stativ")
    catalog_model(dialog, "Stativ").find("[data-test-id='catalog-model-select']").click

    expect(page).to have_content("Stativ added")
    expect(page).not_to have_css("[data-test-id='catalog-dialog']")
    expect(line_of(tripod).find("[data-test-id='line-quantity']")).to have_content(%r{^1$})

    tripods = reservations_of(tripod)
    expect(tripods.size).to eq(1)
    expect(tripods.first.start_date).to eq(next_monday)
    expect(tripods.first.end_date).to eq(next_monday + 4)
    expect(reservations_of(camera).size).to eq(1)
  end
end
