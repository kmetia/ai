(ns kmet.ai.test-tools
  "A tool map in the shape the provider schemas read. The standalone project
   has no application Tool record, so its tests build the plain map.")

(defn make-tool
  [& {:keys [name label description params parameters]}]
  {:name name
   :label label
   :description description
   :parameters (if params
                 {:type "object"
                  :properties (into {}
                                    (map (fn [[k {:keys [type description]}]]
                                           [(clojure.core/name k) {:type (clojure.core/name type)
                                                                   :description description}]))
                                    params)
                  :required (->> params
                                 (remove (comp :optional? val))
                                 (mapv (comp clojure.core/name key)))}
                 (or parameters
                     {:type "object" :properties {} :required []}))})
