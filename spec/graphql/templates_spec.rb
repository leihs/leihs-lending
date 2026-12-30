require "spec_helper"
require_relative "graphql_helper"

describe "templates" do
  let(:requester) { create(:user) }
  let(:pool) { create(:inventory_pool) }
  let(:role) { "lending_manager" }

  before { grant_pool_access(requester, pool, role: role) }

  def template(name, inventory_pool: pool)
    create(:template, name: name, inventory_pool: inventory_pool)
  end

  def fetch_templates(args = "")
    result = query(<<~GQL, requester.id, pool_id: pool.id)
      { templates#{args} { items { id name } totalCount hasNextPage } }
    GQL
    expect(result[:errors]).to be_nil
    result.dig(:data, :templates)
  end

  def names(args = "")
    fetch_templates(args)[:items].map { |t| t[:name] }
  end

  it "returns the pool's templates, ordered by name" do
    b = template("Bravo")
    a = template("Alpha")

    expect(fetch_templates).to eq(
      items: [{id: a.id, name: "Alpha"}, {id: b.id, name: "Bravo"}],
      totalCount: 2,
      hasNextPage: false
    )
  end

  it "matches each word of the term in the name, ignoring case and order" do
    template("Video Set Basic")
    template("Audio Set")

    expect(names('(term: "set")')).to eq(["Audio Set", "Video Set Basic"])
    expect(names('(term: " basic  VIDEO ")')).to eq(["Video Set Basic"])
    expect(names('(term: "basic audio")')).to eq([])
  end

  it "excludes templates of other pools or without a pool, and categories" do
    template("Set elsewhere", inventory_pool: create(:inventory_pool))
    template("Set without pool", inventory_pool: nil)
    category = create(:category, name: "Set category")
    database[:inventory_pools_model_groups].insert(
      inventory_pool_id: pool.id, model_group_id: category.id
    )

    expect(fetch_templates('(term: "Set")')).to eq(items: [], totalCount: 0, hasNextPage: false)
  end

  it "paginates with page and perPage" do
    %w[Alpha Bravo Charlie].each { |name| template(name) }
    pages = [1, 2].map { |page| fetch_templates("(page: #{page}, perPage: 2)") }

    expect(pages.map { |p| p[:items].map { |t| t[:name] } }).to eq([%w[Alpha Bravo], %w[Charlie]])
    expect(pages.map { |p| p[:hasNextPage] }).to eq([true, false])
    expect(pages.map { |p| p[:totalCount] }).to eq([3, 3])
  end

  it "can be requested together with models" do
    create(:item, leihs_model: create(:leihs_model, product: "Video Camera"), inventory_pool: pool)
    template("Video Set")

    result = query(<<~GQL, requester.id, pool_id: pool.id)
      { models(term: "video") { items { name } } templates(term: "video") { items { name } } }
    GQL
    expect_graphql_result(result,
      {models: {items: [{name: "Video Camera"}]}, templates: {items: [{name: "Video Set"}]}})
  end

  context "as group manager" do
    let(:role) { "group_manager" }

    it "returns the pool's templates" do
      template("Alpha")

      expect(names).to eq(["Alpha"])
    end
  end
end
