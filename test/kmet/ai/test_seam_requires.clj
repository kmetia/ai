(ns kmet.ai.test-seam-requires
  "Guard: the seam directions inside kmet.ai that the compiler cannot see.

   kmet.ai is a standalone library: it must never require kmet.app, name the
   app's state-root env vars, or let a wire builder leak into the dispatcher
   except through kmet.ai.wires."
  (:require [babashka.fs :as fs]
            [clojure.string :as str]
            [clojure.test :as t :refer [is testing]]
            [kmet.ai.test-reader :as reader]))

(defn- source-files
  "Every Clojure source file under ROOTS (default: the ai src tree)."
  ([] (source-files ["src/kmet/ai"]))
  ([roots]
   (->> roots
        (mapcat #(fs/glob % "**/*.{clj,cljc}"))
        (map str)
        sort)))

(defn- ns-requires
  "The kmet.* namespace symbols NS-FORM requires. Handles vector entries,
   prefix-list entries and bare symbols."
  [ns-form]
  (when (and (seq? ns-form) (= 'ns (first ns-form)))
    (let [clause (some #(when (and (seq? %) (= :require (first %))) (rest %))
                       ns-form)]
      (if clause
        (letfn [(libs [form prefix]
                  (cond
                    (vector? form) (when (symbol? (first form))
                                     [(symbol (str prefix (when prefix ".") (first form)))])
                    (list? form) (mapcat #(libs % (first form)) (rest form))
                    (symbol? form) [(symbol (str prefix (when prefix ".") form))]
                    :else []))]
          (->> (mapcat #(libs % nil) clause)
               (filter #(str/starts-with? (str %) "kmet."))
               distinct
               set))
        #{}))))

(defn- ns-info [path]
  (when-let [form (reader/read-ns-form path "seam guard")]
    {:ns (second form) :requires (ns-requires form)}))

(def ^:private shared-wire-namespaces
  "The kmet.ai.api modules that are machinery rather than wires."
  '#{kmet.ai.api.shared kmet.ai.api.sse})

(defn- wire-require? [dep]
  (and (str/starts-with? (str dep) "kmet.ai.api.")
       (not (contains? shared-wire-namespaces dep))))

(t/deftest ai-never-reaches-up
  (testing "kmet.ai requires nothing from the app layer"
    (doseq [f (source-files)
            :let [{:keys [ns requires]} (ns-info f)
                  up (filter #(str/starts-with? (str %) "kmet.app") requires)]
            :when (seq up)]
      (is false (str f " (" ns ") must not require the app layer, found: " (vec up))))))

(t/deftest ai-names-no-app-state-root
  (testing "kmet.ai takes the agent dir as an argument, not a KMET_* env var"
    (doseq [f (source-files)
            :let [named (->> (re-seq #"KMET_[A-Z_]+" (slurp f))
                             (map first)
                             distinct
                             sort)]
            :when (seq named)]
      (is false (str f " names " (vec named) " — pass the agent dir instead")))))

(t/deftest wire-builders-are-leaf-entries
  (testing "a wire module is named by kmet.ai.wires alone"
    (doseq [f (source-files)
            :let [{:keys [ns requires]} (ns-info f)
                  wires (filter wire-require? requires)
                  allowed? (or (= ns 'kmet.ai.wires)
                               (str/starts-with? (str ns) "kmet.ai.api."))]
            :when (and (seq wires) (not allowed?))]
      (is false (str f " (" ns ") must not require wire builders " (vec wires)
                     " — only kmet.ai.wires (or another builder) names them")))))

(t/deftest dispatcher-names-no-wire
  (testing "kmet.ai.llm reaches the builders through kmet.ai.wires, nothing else"
    (let [{:keys [requires]} (ns-info "src/kmet/ai/llm.clj")
          direct (filter wire-require? requires)]
      (is (empty? direct)
          (str "kmet.ai.llm must require kmet.ai.wires, found direct wire deps: "
               (vec direct))))))

(t/deftest provider-event-hooks-are-options
  (testing "the hook slot namespace is gone"
    (doseq [f (source-files)
            :let [{:keys [ns requires]} (ns-info f)]
            :when (contains? (set requires) 'kmet.ai.hooks)]
      (is false (str f " (" ns ") requires kmet.ai.hooks; provider events are"
                     " send-message options"))))
  (testing "the slot helpers stay auth's"
    (doseq [f (source-files)
            :let [{:keys [ns requires]} (ns-info f)]
            :when (and (contains? (set requires) 'kmet.ai.slots)
                       (not= ns 'kmet.ai.auth))]
      (is false (str f " (" ns ") requires kmet.ai.slots; only kmet.ai.auth uses it")))))

(t/deftest http-decorator-is-a-pure-decorator
  (testing "kmet.ai.http takes its hooks as arguments and requires nothing from kmet.ai"
    (let [{:keys [requires]} (ns-info "src/kmet/ai/http.clj")
          deps (filter #(str/starts-with? (str %) "kmet.ai") requires)]
      (is (empty? deps)
          (str "kmet.ai.http must stay a decorator over kmet.net.http, found: "
               (vec deps))))))
