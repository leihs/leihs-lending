(ns leihs.lending.client.lib.verification
  (:require
   [clojure.string :refer [blank? join split]]))

(def LEVELS ["NONE_REQUIRED" "USER" "USER_AND_MODEL"])

(def VERIFIABLE-LEVELS ["USER" "USER_AND_MODEL"])

(def PARAM "verification")

(defn levels-for
  "Levels to filter by: group managers only see verifiable ones."
  [group-manager?]
  (if group-manager? VERIFIABLE-LEVELS LEVELS))

(defn default-levels
  "Orders and contracts default: to be verified for group managers, the rest
  for lending managers (as legacy)."
  [group-manager?]
  (if group-manager?
    ["USER_AND_MODEL"]
    ["NONE_REQUIRED" "USER"]))

(defn selected-levels
  "Levels selected in the search params: `default` if the param is absent,
  [] (all) if present but empty."
  [^js search-params default]
  (if (.has search-params PARAM)
    (let [v (.get search-params PARAM)]
      (if (blank? v) [] (split v #",")))
    default))

(defn param-value [levels]
  (join "," levels))
