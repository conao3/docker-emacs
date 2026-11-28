(ns helper.core-test
  (:require [clojure.edn :as edn]
            [clojure.test :refer [deftest is]]
            [clostache.parser :refer [render-resource]]
            [helper.core :refer [validate-args]]))

(deftest validates-image-generation-arguments
  (let [{:keys [action options]} (validate-args ["gen" "--os" "ubuntu"])]
    (is (= "gen" action))
    (is (= "ubuntu" (:os options)))))

(deftest readme-matches-template
  (let [data (edn/read-string (slurp "resources/data.edn"))]
    (is (= (slurp "../README.org")
           (render-resource "README.org.mustache" {:data data})))))

(deftest readme-uses-published-tags
  (let [ids    (map :id (edn/read-string (slurp "resources/data.edn")))
        readme (slurp "../README.org")
        images (map second (re-seq #"(?m)^docker run .*conao3/emacs(\S*)$" readme))
        tags   (map second (re-seq #"(?m)^\| ~(.*)~ \|" readme))]
    (is (= 2 (count images)))
    (is (every? (set (map #(str ":" %) ids)) images))
    (is (= ids tags))))
