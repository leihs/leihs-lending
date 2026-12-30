class Template < Sequel::Model(:model_groups); end

FactoryBot.define do
  factory :template do
    transient do
      inventory_pool { nil }
    end

    type { "Template" }
    name { Faker::Commerce.product_name }
    created_at { DateTime.now }
    updated_at { DateTime.now }

    after(:create) do |template, evaluator|
      if evaluator.inventory_pool
        database[:inventory_pools_model_groups].insert(
          inventory_pool_id: evaluator.inventory_pool.id,
          model_group_id: template.id
        )
      end
    end
  end
end
