(ns leihs.lending.client.lib.back-link
  (:require
   ["react-router" :as router]
   [leihs.lending.client.lib.utils :refer [jc]]))

(defn use-back-state
  "Location state for a `Link` so the target page can return to the current page."
  []
  (let [location (router/useLocation)]
    #js {:backTo (str (.-pathname location) (.-search location))}))

(defn use-back-url
  "Path from location state to return to, or `fallback`.
  Only same-origin paths within the current pool are accepted."
  [fallback]
  (let [location (router/useLocation)
        {:keys [pool-id]} (jc (router/useParams))
        ^js state (.-state location)
        back-to (when state (.-backTo state))
        origin (.. js/window -location -origin)
        url (when (string? back-to)
              (try (js/URL. back-to origin)
                   (catch :default _ nil)))]
    (if (and url
             (= (.-origin url) origin)
             (.startsWith (.-pathname url) (str "/lending/" pool-id "/")))
      (str (.-pathname url) (.-search url))
      fallback)))
