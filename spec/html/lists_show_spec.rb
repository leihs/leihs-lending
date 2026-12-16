require "spec_helper"
require "nokogiri"
require_relative "../graphql/graphql_helper"

describe "value list and picking list pages" do
  let(:pool) { create(:inventory_pool) }
  let(:owner) { create(:user, firstname: "Olga", lastname: "Owner") }
  let(:manager) do
    create(:user, language_locale: "en-GB").tap { |u| grant_pool_access(u, pool, role: "group_manager") }
  end

  def get_list(type, contract, user: manager, pool_id: pool.id)
    Faraday.get("#{LEIHS_LENDING_HTTP_BASE_URL}/lending/#{pool_id}/contracts/#{contract.id}/#{type}") do |req|
      req.headers["Accept"] = "text/html"
      req.headers["Cookie"] = "#{SESSION_COOKIE_NAME}=#{create_session_for(user.id)}"
    end
  end

  def post_selection(ids, user: manager)
    csrf_token = SecureRandom.uuid
    Faraday.post("#{LEIHS_LENDING_HTTP_BASE_URL}/lending/#{pool.id}/reservations/value-list") do |req|
      req.headers["Accept"] = "text/html"
      req.headers["Content-Type"] = "application/x-www-form-urlencoded"
      req.headers["Cookie"] =
        "#{SESSION_COOKIE_NAME}=#{create_session_for(user.id)}; #{ANTI_CSRF_COOKIE_NAME}=#{csrf_token}"
      req.body = URI.encode_www_form([["csrf-token", csrf_token]] + ids.map { |id| ["ids", id] })
    end
  end

  # Contract and lines must be created in one transaction, with `owner` and
  # `pool` existing beforehand (see contract_show_spec.rb).
  def create_contract(*lines)
    attrs = {user: owner, inventory_pool: pool}
    Sequel::Model.db.transaction do
      db_with_disabled_triggers do
        create(:contract, **attrs).tap do |contract|
          lines.each do |line|
            create(:reservation, {**attrs, order: nil, contract_id: contract.id, status: "signed"}.merge(line))
          end
        end
      end
    end
  end

  def item_line(product, code, item: {}, **attrs)
    model = create(:leihs_model, product: product)
    item = create(:item, leihs_model: model, inventory_pool: pool, owner: pool, inventory_code: code, **item)
    {leihs_model: model, item_id: item.id, **attrs}
  end

  def returned(line)
    line.merge(status: "closed", returned_date: Date.today, returned_to_user_id: manager.id)
  end

  def texts(node, selector)
    node.css(selector).map { |n| n.text.strip }
  end

  %w[value-list picking-list].each do |type|
    describe "authorization of the contract's #{type}" do
      let(:contract) { create_contract(item_line("Camera", "CAM1")) }

      it "allows a group manager of the pool" do
        expect(get_list(type, contract).status).to eq(200)
      end

      it "denies the borrower" do
        expect(get_list(type, contract, user: owner).status).to eq(403)
      end

      it "returns 404 for a contract of another pool" do
        other_pool = create(:inventory_pool)
        grant_pool_access(manager, other_pool)
        expect(get_list(type, contract, pool_id: other_pool.id).status).to eq(404)
      end
    end
  end

  describe "value list of a contract" do
    it "lists open and returned items separately, each with its total" do
      option = create(:option, inventory_pool: pool, product: "Cable", price: 10)
      contract = create_contract(
        item_line("Camera", "CAM1", item: {price: 1000}),
        {leihs_model: nil, option_id: option.id, quantity: 3},
        returned(item_line("Tripod", "TRI1", item: {price: 200}))
      )

      doc = Nokogiri::HTML(get_list("value-list", contract).body)
      expect(texts(doc, "h2")).to eq(["Borrowed Items", "Returned Items"])

      open, returned = doc.css("section.list")
      expect(texts(open, "tbody .model_name")).to eq(["Cable", "Camera"])
      expect(texts(open, "tbody .consecutive_number")).to eq(["1/3", "4"])
      expect(texts(open, "tfoot .quantity")).to eq(["4"])
      expect(texts(open, "tfoot .value").first).to start_with("1,030.00")

      expect(texts(returned, "tbody .model_name")).to eq(["Tripod"])
      expect(texts(returned, "tbody .consecutive_number")).to eq(["5"])
      expect(texts(returned, "tbody .returning_date").first).to start_with(Date.today.strftime("%d/%m/%Y"))
      expect(texts(returned, "tfoot .value").first).to start_with("200.00")
    end

    it "leaves out an empty table" do
      doc = Nokogiri::HTML(get_list("value-list", create_contract(item_line("Camera", "CAM1"))).body)
      expect(texts(doc, "h2")).to eq(["Borrowed Items"])
    end
  end

  describe "picking list of a contract" do
    it "groups by end date and sorts by location, options last" do
      option = create(:option, inventory_pool: pool, product: "Cable")
      early = {end_date: (Date.today + 1).to_s, start_date: Date.today.to_s}
      late = {end_date: (Date.today + 9).to_s, start_date: Date.today.to_s}
      contract = create_contract(
        item_line("Late", "LATE1", **late),
        {leihs_model: nil, option_id: option.id, **early},
        item_line("In B", "B1", item: {room: create(:room, name: "B-Room"), shelf: "7"}, **early),
        item_line("In A", "A1", item: {room: create(:room, name: "A-Room")}, **early)
      )

      doc = Nokogiri::HTML(get_list("picking-list", contract).body)
      expect(texts(doc, "th.end_date"))
        .to eq([early, late].map { |d| "End date: #{Date.parse(d[:end_date]).strftime("%d/%m/%Y")}" })

      first = doc.at_css("section.list")
      expect(texts(first, "tbody .inventory_code")).to eq(["A1", "B1", option.inventory_code])
      expect(texts(first, "tbody .location")).to eq(["A-Room", "B-Room / 7", "Location not defined"])
      expect(doc.css(".pickup_location")).to be_empty
    end

    it "shows the pickup location, or the pool's default, when enabled" do
      database[:inventory_pools].where(id: pool.id)
        .update(enable_alternative_pickup_locations: true, default_pickup_location_name: "Main Warehouse")
      pickup_location = create(:pickup_location, inventory_pool: pool, name: "Alt Desk")
      contract = create_contract(
        item_line("Camera", "CAM1", pickup_location_id: pickup_location.id),
        item_line("Tripod", "TRI1")
      )

      doc = Nokogiri::HTML(get_list("picking-list", contract).body)
      expect(texts(doc, "thead .pickup_location")).to eq(["Pickup location"])
      expect(texts(doc, "tbody .pickup_location")).to contain_exactly("Alt Desk", "Main Warehouse")
    end
  end

  describe "value list of selected reservations" do
    let(:model) { create(:leihs_model, product: "Camera") }
    let(:order) { create(:order, user: owner, inventory_pool: pool, state: "submitted") }

    def reserve(**attrs)
      create(:reservation, user: owner, inventory_pool: pool, order: order, leihs_model: model, **attrs)
    end

    it "merges unassigned lines of the same model and end date" do
      monday = Date.today.next_occurring(:monday)
      ids = [4, 4, 5].map { |days| reserve(start_date: monday.to_s, end_date: (monday + days).to_s).id }

      doc = Nokogiri::HTML(post_selection(ids).body)
      expect(texts(doc, "tbody .quantity")).to contain_exactly("2", "1")
      expect(texts(doc, "tfoot .quantity")).to eq(["3"])
    end

    it "values unassigned lines by the model's costliest borrowable item" do
      item = {leihs_model: model, inventory_pool: pool, owner: pool}
      create(:item, **item, price: 100)
      create(:item, **item, price: 300)
      create(:item, **item, price: 900, retired: Date.today, retired_reason: "broken")
      create(:item, **item, price: 800, is_borrowable: false)

      doc = Nokogiri::HTML(post_selection([reserve.id, reserve.id]).body)
      expect(texts(doc, "tfoot .value").first).to start_with("600.00")
    end

    it "returns 404 for a reservation of another pool" do
      other_pool = create(:inventory_pool)
      foreign = create(:reservation, user: owner, inventory_pool: other_pool, leihs_model: model,
        order: create(:order, user: owner, inventory_pool: other_pool, state: "submitted"))
      expect(post_selection([reserve.id, foreign.id]).status).to eq(404)
    end

    it "returns 404 for a malformed id" do
      expect(post_selection(["foo"]).status).to eq(404)
    end

    it "denies the borrower" do
      expect(post_selection([reserve.id], user: owner).status).to eq(403)
    end
  end
end
