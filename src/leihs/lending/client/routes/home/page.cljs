(ns leihs.lending.client.routes.home.page
  (:require
   ["@@/card" :refer [Card CardContent CardFooter CardHeader CardTitle]]
   ["@@/table" :refer [Table TableBody TableCell TableHead TableHeader
                       TableRow]]
   ["react-i18next" :refer [useTranslation]]
   ["react-router" :refer [Link useRouteLoaderData]]
   [leihs.lending.client.components.typo :refer [Typo]]
   [uix.core :as uix :refer [$ defui]]))

(defui page []
  (let [[t] (useTranslation)
        data (useRouteLoaderData "root")
        pools (-> data :currentUser :availablePools)]
    ($ :<>
       ($ Card {:class-name "mt-12 mb-6 overflow-hidden pb-0"}
          ($ CardHeader
             ($ CardTitle (t "root.title")))
          ($ CardContent

             ($ :div {:class-name "border rounded-md"}
                ($ Table
                   ($ TableHeader
                      ($ TableRow {:class-name "hover:bg-transparent"}
                         ($ TableHead {:class-name "text-muted-foreground"}
                            (t "root.pools.name"))
                         ($ TableHead {:class-name "text-muted-foreground"}
                            (t "root.pools.role"))))

                   ($ TableBody
                      (for [pool pools]
                        ($ TableRow {:key (:id pool)
                                     :data-test-id "pool-row"
                                     :class-name "odd:bg-muted/50 odd:hover:bg-muted odd:has-aria-expanded:bg-muted"}
                           ($ TableCell
                              ($ Typo {:variant "link"}
                                 ($ Link {:class-name "underline"
                                          :to (str (:id pool))}
                                    (:name pool))))
                           ($ TableCell {:data-test-id "pool-role"}
                              (t (str "root.pools.roles." (:role pool))))))))))

          ($ CardFooter {:class-name "py-3 px-6 border-t-[1px] bg-muted/50 flex items-center justify-end gap-6"}
             ($ Typo {:variant "link"}
                ($ Link {:to "debug"}
                   (t "root.debug")))
             ($ Typo {:variant "link"}
                ($ :a {:target "_blank"
                       :href "/lending/graphiql"}
                   (t "root.api_browser"))))))))
