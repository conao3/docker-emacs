(ns helper.core-test
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.java.shell :refer [sh]]
            [clojure.string :as string]
            [clojure.test :refer [deftest is]]
            [clostache.parser :refer [render-resource]]
            [helper.core :refer [action-build action-push validate-args]]))

(defn docker-commands [action & args]
  (let [commands (atom [])]
    (with-redefs [sh (fn [& command]
                       (swap! commands conj command)
                       {:exit 0 :out "" :err ""})]
      (with-out-str
        (action (:options (validate-args (cons "build" args))))))
    @commands))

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

(deftest generated-files-match-templates
  (let [data (edn/read-string (slurp "resources/data.edn"))]
    (is (= (slurp "../Makefile")
           (render-resource "Makefile.mustache" {:data data})))
    (is (= (slurp "../.travis.yml")
           (render-resource ".travis.yml.mustache" {:data data})))
    (doseq [{:keys [id os] :as image} data]
      (is (= (slurp (format "../Dockerfiles/Dockerfile-%s" id))
             (render-resource (format "Dockerfile-%s.mustache" os) image))))))

(deftest dockerfiles-name-published-tags
  (doseq [id (map :id (edn/read-string (slurp "resources/data.edn")))]
    (is (= [(format "conao3/emacs:%s" id)]
           (map second (re-seq #"(?m)^# Image from this Dockerfile tagged as (.*)$"
                               (slurp (format "../Dockerfiles/Dockerfile-%s" id))))))))

(deftest build-uses-data-images
  (let [ids (map :id (edn/read-string (slurp "resources/data.edn")))]
    (is (= (for [id ids]
             ["docker" "image" "build"
              "-t" (str "conao3/emacs:" id)
              "-f" (str "Dockerfiles/Dockerfile-" id)
              "." :dir ".."])
           (docker-commands action-build)))
    (is (= ["conao3/emacs:ubuntu-std-26.2"]
           (map #(nth % 4) (docker-commands action-build "--os" "ubuntu" "--type" "std" "--version" "26.2"))))))

(deftest push-uses-data-images
  (let [ids (map :id (edn/read-string (slurp "resources/data.edn")))]
    (is (= (for [id ids] ["docker" "push" (str "conao3/emacs:" id)])
           (docker-commands action-push)))
    (is (= [["docker" "push" "conao3/emacs:alpine-min-25.3"]]
           (docker-commands action-push "--os" "alpine" "--type" "min" "--version" "25.3")))))

(deftest docker-failure-stops-build-and-push
  (doseq [action [action-build action-push]]
    (with-redefs [sh (fn [& _] {:exit 1 :out "" :err "docker failed"})]
      (is (thrown-with-msg? clojure.lang.ExceptionInfo #"docker failed"
                            (with-out-str (action {:os "all" :type "all" :version "all"})))))))

(deftest make-push-uses-data-images
  (let [ids (map :id (edn/read-string (slurp "resources/data.edn")))
        out (:out (sh "make" "-n" "push" :dir ".."))]
    (is (= (map #(str "docker push conao3/emacs:" %) ids)
           (filter #(string/starts-with? % "docker push") (string/split-lines out))))))

(deftest make-keeps-built-images-up-to-date
  (let [dir        (.toFile (java.nio.file.Files/createTempDirectory
                             "docker-emacs" (make-array java.nio.file.attribute.FileAttribute 0)))
        dockerfile (io/file dir "Dockerfiles/Dockerfile-alpine-std-26.2")
        stamp      (io/file dir ".make/build-alpine-std-26.2")
        up-to-date #(:exit (sh "make" "-q" ".make/build-alpine-std-26.2" :dir dir))]
    (try
      (doseq [file [dockerfile stamp]]
        (io/make-parents file)
        (spit file ""))
      (io/copy (io/file "../Makefile") (io/file dir "Makefile"))
      (.setLastModified dockerfile 1000000000000)
      (.setLastModified stamp 1000000001000)
      (.setLastModified (.getParentFile stamp) 1000000002000)
      (is (= 0 (up-to-date)))
      (.setLastModified dockerfile 1000000003000)
      (is (= 1 (up-to-date)))
      (finally
        (run! io/delete-file (reverse (file-seq dir)))))))

(deftest make-build-runs-without-a-terminal
  (let [runs (filter #(string/starts-with? % "docker container run")
                     (string/split-lines (:out (sh "make" "-n" "-B" "build" :dir ".."))))]
    (is (seq runs))
    (is (not-any? #(re-find #" (-it|-t|--tty) " %) runs))))

(deftest alpine-dockerfiles-fetch-sources-over-https
  (doseq [{:keys [id os branch]} (edn/read-string (slurp "resources/data.edn"))
          :when (= "alpine" os)]
    (is (string/includes? (slurp (format "../Dockerfiles/Dockerfile-%s" id))
                          (format "curl -fvLO https://ftp.gnu.org/pub/gnu/emacs/%s.tar.gz" branch)))))
