require "spec_helper"
require_relative "graphql_helper"

describe "categories" do
  let(:requester) { create(:user) }
  let(:pool) { create(:inventory_pool) }

  before { grant_pool_access(requester, pool) }

  def categories
    result = query(<<~GQL, requester.id, pool_id: pool.id)
      { categories { id name children { id name children { id name } } } }
    GQL
    expect(result[:errors]).to be_nil
    result.dig(:data, :categories)
  end

  def link_model(category, item_pool: pool, **item_attrs)
    model = create(:leihs_model)
    create(:item, leihs_model: model, inventory_pool: item_pool, **item_attrs)
    ModelLink.create(model_group_id: category.id, model_id: model.id)
  end

  def nest(parent, child, label: nil)
    ModelGroupLink.create(parent_id: parent.id, child_id: child.id, label: label)
  end

  it "returns roots with nested children, sorted by name" do
    root = create(:category, name: "Root")
    child_b = create(:category, name: "B child")
    child_a = create(:category, name: "A child")
    nest(root, child_b)
    nest(root, child_a)
    link_model(child_a)
    link_model(child_b)

    expect(categories).to eq [{
      id: root.id.to_s,
      name: "Root",
      children: [
        {id: child_a.id.to_s, name: "A child", children: []},
        {id: child_b.id.to_s, name: "B child", children: []}
      ]
    }]
  end

  it "uses the link label as the child's name" do
    root = create(:category, name: "Root")
    child = create(:category, name: "Name")
    nest(root, child, label: "Label")
    link_model(child)

    expect(categories.dig(0, :children, 0, :name)).to eq "Label"
  end

  it "keeps ancestors of categories with lendable models" do
    root = create(:category)
    child = create(:category)
    grandchild = create(:category)
    nest(root, child)
    nest(child, grandchild)
    link_model(grandchild)

    expect(categories.dig(0, :children, 0, :children, 0, :id)).to eq grandchild.id.to_s
  end

  it "excludes categories without lendable models in the pool" do
    root = create(:category)
    empty = create(:category)
    nest(root, empty)
    link_model(root)
    link_model(create(:category), item_pool: create(:inventory_pool))
    link_model(create(:category), retired: Date.today)

    expect(categories).to eq [{id: root.id.to_s, name: root.name, children: []}]
  end
end
