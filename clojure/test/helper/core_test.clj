(ns helper.core-test
  (:require [clojure.test :refer [deftest is]]
            [helper.core :refer [validate-args]]))

(deftest validates-image-generation-arguments
  (let [{:keys [action options]} (validate-args ["gen" "--os" "ubuntu"])]
    (is (= "gen" action))
    (is (= "ubuntu" (:os options)))))
