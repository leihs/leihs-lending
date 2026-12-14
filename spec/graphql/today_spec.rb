require "spec_helper"
require_relative "graphql_helper"

TODAY_GQL = <<~GQL
  query { today }
GQL

describe "today" do
  let(:user) { create(:user) }
  let(:pool) { create(:inventory_pool) }

  before { grant_pool_access(user, pool) }

  def today
    query(TODAY_GQL, user.id, pool_id: pool.id)
  end

  ["Pacific/Kiritimati", "Pacific/Pago_Pago"].each do |zone|
    it "returns the current date in #{zone} when set in the settings" do
      database[:settings].update(time_zone: zone)
      expect_graphql_result(today, {today: Time.now.in_time_zone(zone).to_date.to_s})
    end
  end
end
