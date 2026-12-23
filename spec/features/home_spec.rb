require "features_helper"
require_relative "shared/common"

feature "Home page" do
  let(:user) { FactoryBot.create(:user, language_locale: "en-GB") }

  def grant(role, name)
    FactoryBot.create(:inventory_pool, name: name).tap do |pool|
      database[:direct_access_rights].insert(
        id: SecureRandom.uuid, user_id: user.id,
        inventory_pool_id: pool.id, role: role
      )
    end
  end

  def pool_row(name)
    find("[data-test-id='pool-row']", text: name)
  end

  scenario "lists the managed pools with the user's role in each" do
    grant("group_manager", "Pool A")
    grant("lending_manager", "Pool B")
    grant("inventory_manager", "Pool C")
    grant("customer", "Pool D")

    sign_in(user)
    visit "/lending/"

    expect(page).to have_css("[data-test-id='pool-row']", count: 3)
    expect(pool_row("Pool A").find("[data-test-id='pool-role']")).to have_content("Group manager")
    expect(pool_row("Pool B").find("[data-test-id='pool-role']")).to have_content("Lending manager")
    expect(pool_row("Pool C").find("[data-test-id='pool-role']")).to have_content("Inventory manager")
    expect(page).not_to have_css("[data-test-id='pool-row']", text: "Pool D")
  end
end
