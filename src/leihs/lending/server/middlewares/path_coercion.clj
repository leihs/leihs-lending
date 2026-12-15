(ns leihs.lending.server.middlewares.path-coercion)

(defn wrap-not-found
  "Answers malformed path parameters (e.g. a non-UUID id) with 404 instead of
  letting the coercion exception become a 500."
  [handler]
  (fn [request]
    (try
      (handler request)
      (catch clojure.lang.ExceptionInfo e
        (let [{:keys [type in]} (ex-data e)]
          (if (and (= type :reitit.coercion/request-coercion)
                   (= in [:request :path-params]))
            {:status 404
             :headers {"Content-Type" "text/plain"}
             :body "Not Found"}
            (throw e)))))))
