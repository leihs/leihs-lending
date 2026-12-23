require "spec_helper"
require "nokogiri"
require_relative "../graphql/graphql_helper"

describe "instance banner" do
  let(:pool) { create(:inventory_pool) }
  let(:manager) do
    create(:user).tap { |u| grant_pool_access(u, pool, role: "group_manager") }
  end

  def get_html(path, user: nil)
    Faraday.get("#{LEIHS_LENDING_HTTP_BASE_URL}#{path}") do |req|
      req.headers["Accept"] = "text/html"
      req.headers["Cookie"] = user ? "#{SESSION_COOKIE_NAME}=#{create_session_for(user.id)}" : ""
    end
  end

  def set_banner(text)
    database[:system_and_security_settings].update(instance_banner_text: text)
  end

  it "is absent when the text is not set" do
    resp = get_html("/lending/#{pool.id}/", user: manager)
    expect(resp.status).to eq 200
    expect(resp.headers["x-robots-tag"]).to be_nil
    doc = Nokogiri::HTML(resp.body)
    expect(doc.at_css("#leihs-instance-banner")).to be_nil
    expect(doc.at_css("meta[name='robots']")).to be_nil
  end

  it "is on the sign-in page and the app when set" do
    set_banner "STAGING"
    [["/sign-in", nil], ["/lending/#{pool.id}/", manager]].each do |path, user|
      resp = get_html(path, user: user)
      expect(resp.status).to eq 200
      expect(resp.headers["x-robots-tag"]).to eq "noindex, nofollow"
      doc = Nokogiri::HTML(resp.body)
      expect(doc.at_css("body > #leihs-instance-banner").text).to eq "STAGING"
      expect(doc.at_css("head > meta[name='robots']")["content"])
        .to eq "noindex,nofollow"
      expect(doc.css("head > style").map(&:text).join)
        .to include "@media print { #leihs-instance-banner { display: none; } }"
    end
  end
end
