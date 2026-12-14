require "spec_helper"
require_relative "graphql_helper"

describe "option images" do
  let(:user) { create(:user) }
  let(:pool) { create(:inventory_pool) }
  let(:option) { create(:option, inventory_pool: pool) }
  let(:start_date) { Date.today.next_occurring(:monday) }

  before { grant_pool_access(user, pool) }

  def add_image(option, content:, thumbnail_content:)
    image_id = database[:images].insert(
      target_id: option.id, target_type: "Option",
      filename: "image.jpg", content_type: "image/jpeg", content: content
    )
    database[:images].insert(
      target_id: option.id, target_type: "Option", parent_id: image_id, thumbnail: true,
      filename: "image_thumb.jpg", content_type: "image/jpeg", content: thumbnail_content
    )
    image_id
  end

  def option_images
    query(<<~GQL, user.id, pool_id: pool.id)
      mutation {
        createOptionReservation(userId: "#{user.id}", optionId: "#{option.id}",
                                startDate: "#{start_date}", endDate: "#{start_date + 4}") {
          option { thumbnailUrl imageUrl }
        }
      }
    GQL
  end

  it "are those of the cover image" do
    add_image(option, content: "T1RIRVI=", thumbnail_content: "T1RIRVJfVEg=")
    cover_id = add_image(option, content: "Q09WRVI=", thumbnail_content: "VEhVTUI=")
    option.update(cover_image_id: cover_id)

    expect_graphql_result(option_images, {
      createOptionReservation: {
        option: {thumbnailUrl: "data:image/jpeg;base64,VEhVTUI=",
                 imageUrl: "data:image/jpeg;base64,Q09WRVI="}
      }
    })
  end

  it "are those of an attached image without a cover" do
    add_image(option, content: "RlVMTA==", thumbnail_content: "VEhVTUI=")

    expect_graphql_result(option_images, {
      createOptionReservation: {
        option: {thumbnailUrl: "data:image/jpeg;base64,VEhVTUI=",
                 imageUrl: "data:image/jpeg;base64,RlVMTA=="}
      }
    })
  end

  it "are null without any image" do
    expect_graphql_result(option_images, {
      createOptionReservation: {option: {thumbnailUrl: nil, imageUrl: nil}}
    })
  end
end
