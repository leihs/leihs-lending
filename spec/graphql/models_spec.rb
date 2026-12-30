require "spec_helper"
require_relative "graphql_helper"

describe "models" do
  let(:requester) { create(:user) }
  let(:pool) { create(:inventory_pool) }

  before { grant_pool_access(requester, pool) }

  def search_models(term, category_id: nil)
    category_arg = category_id ? %(, categoryId: "#{category_id}") : ""
    query(<<~GQL, requester.id, pool_id: pool.id)
      { models(term: "#{term}"#{category_arg}) { items { id name manufacturer } } }
    GQL
  end

  def model_with_item(product)
    create(:leihs_model, product: product).tap do |model|
      create(:item, leihs_model: model, inventory_pool: pool)
    end
  end

  def link(category, model)
    ModelLink.create(model_group_id: category.id, model_id: model.id)
  end

  def nest(parent, child)
    ModelGroupLink.create(parent_id: parent.id, child_id: child.id)
  end

  def model_ids(result)
    result.dig(:data, :models, :items).map { |m| m[:id] }
  end

  it "returns models with an item in the pool matching the term" do
    match = create(:leihs_model, product: "Alpha Camera", manufacturer: "Canon")
    create(:item, leihs_model: match, inventory_pool: pool)

    result = search_models("Alpha")
    ids = result.dig(:data, :models, :items).map { |m| m[:id] }
    expect(ids).to eq([match.id.to_s])
  end

  it "matches across manufacturer and product together" do
    match = create(:leihs_model, product: "Camera", manufacturer: "Canon")
    create(:item, leihs_model: match, inventory_pool: pool)

    result = search_models("Canon Camera")
    ids = result.dig(:data, :models, :items).map { |m| m[:id] }
    expect(ids).to eq([match.id.to_s])
  end

  it "excludes models without an item in the pool" do
    create(:leihs_model, product: "Orphan Lens")

    result = search_models("Orphan")
    expect_graphql_result(result, {models: {items: []}})
  end

  it "excludes models with an item in a different pool" do
    other_pool = create(:inventory_pool)
    model = create(:leihs_model, product: "Elsewhere Tripod")
    create(:item, leihs_model: model, inventory_pool: other_pool)

    result = search_models("Elsewhere")
    expect_graphql_result(result, {models: {items: []}})
  end

  it "excludes retired items" do
    model = create(:leihs_model, product: "Retired Mic")
    create(:item, leihs_model: model, inventory_pool: pool, retired: Date.today)

    result = search_models("Retired")
    expect_graphql_result(result, {models: {items: []}})
  end

  it "excludes package child items" do
    parent = create(:item, inventory_pool: pool)
    model = create(:leihs_model, product: "Package Child")
    create(:item, leihs_model: model, inventory_pool: pool, parent_id: parent.id)

    result = search_models("Package")
    expect_graphql_result(result, {models: {items: []}})
  end

  it "returns all pool-accessible models when term is omitted" do
    model = create(:leihs_model)
    create(:item, leihs_model: model, inventory_pool: pool)

    result = query(<<~GQL, requester.id, pool_id: pool.id)
      { models { items { id } } }
    GQL
    ids = result.dig(:data, :models, :items).map { |m| m[:id] }
    expect(ids).to include(model.id.to_s)
  end

  it "orders by name" do
    b = model_with_item("Bravo")
    a = model_with_item("Alpha")

    expect(model_ids(search_models(""))).to eq([a.id, b.id].map(&:to_s))
  end

  it "paginates with page, perPage and totalCount" do
    models = %w[Alpha Bravo Charlie].map { |name| model_with_item(name) }
    result = query(<<~GQL, requester.id, pool_id: pool.id)
      { models(page: 2, perPage: 2) { items { id } totalCount } }
    GQL
    expect_graphql_result(result, {models: {items: [{id: models[2].id.to_s}], totalCount: 3}})
  end

  it "tells whether there is a next page" do
    %w[Alpha Bravo Charlie Delta].each { |name| model_with_item(name) }
    has_next_page = lambda do |page, per_page|
      result = query(<<~GQL, requester.id, pool_id: pool.id)
        { models(page: #{page}, perPage: #{per_page}) { hasNextPage } }
      GQL
      result.dig(:data, :models, :hasNextPage)
    end

    expect(has_next_page.call(1, 3)).to be true
    expect(has_next_page.call(2, 3)).to be false
    expect(has_next_page.call(2, 2)).to be false
  end

  describe "categoryId" do
    let(:root) { create(:category) }
    let(:child) { create(:category) }
    let(:grandchild) { create(:category) }

    before do
      nest(root, child)
      nest(child, grandchild)
    end

    it "includes models of the category itself" do
      model = model_with_item("Direct")
      link(root, model)

      expect(model_ids(search_models("", category_id: root.id))).to eq([model.id.to_s])
    end

    it "includes models of descendant categories" do
      model = model_with_item("Deep")
      link(grandchild, model)

      expect(model_ids(search_models("", category_id: root.id))).to eq([model.id.to_s])
    end

    it "excludes models of ancestor and unrelated categories" do
      link(root, model_with_item("Ancestor"))
      link(create(:category), model_with_item("Unrelated"))

      expect(model_ids(search_models("", category_id: child.id))).to eq([])
    end

    it "returns a model linked to several matching categories once" do
      model = model_with_item("Twice")
      link(root, model)
      link(grandchild, model)

      expect(model_ids(search_models("", category_id: root.id))).to eq([model.id.to_s])
    end

    it "terminates on cyclic links" do
      nest(grandchild, root)
      model = model_with_item("Cycle")
      link(child, model)

      expect(model_ids(search_models("", category_id: root.id))).to eq([model.id.to_s])
    end

    it "combines with term" do
      match = model_with_item("Alpha Cam")
      link(root, match)
      link(root, model_with_item("Bravo Cam"))
      model_with_item("Alpha Outside")

      expect(model_ids(search_models("Alpha", category_id: root.id))).to eq([match.id.to_s])
    end

    it "returns nothing for an unknown category" do
      model_with_item("Any")

      expect(model_ids(search_models("", category_id: SecureRandom.uuid))).to eq([])
    end
  end

  describe "availableFor" do
    let(:customer) { create(:user) }
    let(:start_date) { Date.today + 7 }
    let(:end_date) { Date.today + 9 }

    def available_models(quantity: 1, from: start_date, to: end_date, args: "")
      query(<<~GQL, requester.id, pool_id: pool.id)
        { models(availableFor: {startDate: "#{from}", endDate: "#{to}",
                                userId: "#{customer.id}", quantity: #{quantity}} #{args}) {
            items { name } totalCount hasNextPage } }
      GQL
    end

    def names(result)
      expect(result[:errors]).to be_nil
      result.dig(:data, :models, :items).map { |m| m[:name] }
    end

    def next_page?(result)
      result.dig(:data, :models, :hasNextPage)
    end

    def model_with_items(product, count, **attrs)
      create(:leihs_model, product: product).tap do |model|
        count.times { create(:item, leihs_model: model, inventory_pool: pool, **attrs) }
      end
    end

    def reserve(model, from: start_date, to: end_date)
      other_user = create(:user)
      create(:reservation,
        user: other_user,
        inventory_pool: pool,
        leihs_model: model,
        order: create(:order, user: other_user, inventory_pool: pool, state: "submitted"),
        start_date: from.to_s,
        end_date: to.to_s)
    end

    def unavailable_model(product)
      model_with_item(product).tap { |model| reserve(model) }
    end

    it "fills the pages past unavailable models, without gaps or duplicates" do
      %w[A C E].each { |name| unavailable_model(name) }
      %w[B D F G H].each { |name| model_with_item(name) }

      pages = (1..3).map { |page| available_models(args: "page: #{page}, perPage: 2") }
      expect(pages.map { |p| names(p) }).to eq([%w[B D], %w[F G], %w[H]])
      expect(pages.map { |p| next_page?(p) }).to eq([true, true, false])
    end

    it "has no next page when only unavailable models follow" do
      %w[A B].each { |name| model_with_item(name) }
      unavailable_model("C")

      result = available_models(args: "perPage: 2")
      expect(names(result)).to eq(%w[A B])
      expect(next_page?(result)).to be false
    end

    it "returns an empty list and no total count when nothing is available" do
      unavailable_model("A")

      expect_graphql_result(available_models,
        {models: {items: [], totalCount: nil, hasNextPage: false}})
    end

    it "only considers reservations within the period" do
      reserve(model_with_item("Before"), from: start_date - 3, to: start_date - 1)
      reserve(model_with_item("Last day"), from: end_date, to: end_date + 2)

      expect(names(available_models)).to eq(["Before"])
    end

    it "requires the given quantity" do
      model_with_items("One", 1)
      model_with_items("Two", 2)
      reserve(model_with_items("Two, one reserved", 2))

      expect(names(available_models(quantity: 2))).to eq(["Two"])
    end

    it "considers the entitlement groups of the user" do
      group = create(:entitlement_group, inventory_pool: pool)
      create(:entitlement, leihs_model: model_with_item("Entitled"),
        entitlement_group: group, quantity: 1)
      expect(names(available_models)).to eq([])

      create(:entitlement_groups_direct_user, user: customer, entitlement_group: group)
      expect(names(available_models)).to eq(["Entitled"])
    end

    it "excludes models without borrowable items, even with entitlements" do
      model_with_items("Unborrowable", 1, is_borrowable: false)
      group = create(:entitlement_group, inventory_pool: pool)
      create(:entitlement_groups_direct_user, user: customer, entitlement_group: group)
      create(:entitlement, leihs_model: model_with_items("Entitled", 1, is_borrowable: false),
        entitlement_group: group, quantity: 1)

      expect(names(available_models)).to eq([])
    end

    it "ignores items of other pools" do
      model = unavailable_model("Shared")
      create(:item, leihs_model: model, inventory_pool: create(:inventory_pool))

      expect(names(available_models)).to eq([])
    end

    it "combines with term and category" do
      category = create(:category)
      link(category, model_with_item("Alpha Cam"))
      link(category, unavailable_model("Alpha Reserved"))
      link(category, model_with_item("Bravo Cam"))
      model_with_item("Alpha Outside")

      result = available_models(args: %(term: "Alpha", categoryId: "#{category.id}"))
      expect(names(result)).to eq(["Alpha Cam"])
    end

    it "fails when endDate is before startDate" do
      expect_graphql_error(available_models(from: end_date, to: start_date), status: 422)
    end

    it "fails when quantity is less than 1" do
      expect_graphql_error(available_models(quantity: 0), status: 422)
    end
  end

  describe "model(id)" do
    def fetch_model(id)
      query(<<~GQL, requester.id, pool_id: pool.id)
        { model(id: "#{id}") { id name manufacturer } }
      GQL
    end

    it "returns the model regardless of pool" do
      model = create(:leihs_model, product: "Lone Lens", manufacturer: "Zeiss")

      expect_graphql_result(fetch_model(model.id),
        {model: {id: model.id.to_s, name: "Lone Lens", manufacturer: "Zeiss"}})
    end

    it "fails with 404 for an unknown id" do
      expect_graphql_error(fetch_model(SecureRandom.uuid), status: 404)
    end
  end
end
