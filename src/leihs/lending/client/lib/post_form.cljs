(ns leihs.lending.client.lib.post-form
  (:require
   [leihs.lending.client.lib.csrf :as csrf]))

(defn- hidden-input [name value]
  (doto (js/document.createElement "input")
    (-> .-type (set! "hidden"))
    (-> .-name (set! name))
    (-> .-value (set! value))))

(defn open-in-new-tab!
  "Posts `params`, a seq of name/value pairs, and shows the response in a new tab."
  [url params]
  (let [form (js/document.createElement "form")]
    (set! (.-method form) "post")
    (set! (.-action form) url)
    (set! (.-target form) "_blank")
    (doseq [[name value] (cons [csrf/token-field-name csrf/token] params)]
      (.append form (hidden-input name value)))
    (.append js/document.body form)
    (.submit form)
    (.remove form)))
