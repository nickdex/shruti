(ns shruti.infra.smriti-command
  "Smriti's authenticated HTTP wire mapping.

   A capture becomes a scripted journal command, and the same configured
   connection reads the User's Spaces and ordered quick picks for the
   destination pills. The mapping lives apart from the transport that
   sends it, so the transport stays usable for any JSON command
   endpoint. Only non-secret Space ids and names leave the native bridge;
   the bearer key never reaches JavaScript."
  (:require [clojure.string :as str]
            [shruti.infra.command-transport :as transport]))

(def command-path
  "Smriti's command API path. It never changes, so the setup screen shows it as
   a label and the app appends it to whatever server host the user enters."
  "/api/command")

(def spaces-path
  "Smriti's authenticated Space discovery path. It lists every Space the key's
   User currently belongs to plus that User's ordered quick picks."
  "/api/spaces")

(defn- without-trailing-slashes [url]
  (str/replace url #"/+$" ""))

(defn base-url
  "The server origin behind a stored endpoint URL, so the setup screen can show
   and edit the host without duplicating the fixed command path."
  [url]
  (let [url (without-trailing-slashes (str/trim (or url "")))]
    (if (str/ends-with? url command-path)
      (subs url 0 (- (count url) (count command-path)))
      url)))

(defn endpoint-url
  "The full POST target: the entered server host plus the fixed command path.
   Accepts an origin, a trailing-slash variant, or an already complete command
   URL, so pasting a saved endpoint keeps working."
  [url]
  (let [base (base-url url)]
    (cond
      (str/blank? base) ""
      (str/ends-with? base command-path) base
      :else (str base command-path))))

(defn spaces-endpoint-url
  "The full GET target for Space discovery on the same server origin. Blank
   when no server is configured, so the caller can refuse before asking the
   native bridge for a credential."
  [url]
  (let [base (base-url url)]
    (if (str/blank? base)
      ""
      (str base spaces-path))))

(defn- submitted-text [request]
  (some-> (get-in request [:local :submitted :text])
          str
          str/trim
          not-empty))

(defn- final-text [request]
  (or (submitted-text request)
      (some-> (or (get-in request [:content :transcript])
                  (get-in request [:content :text]))
              str
              str/trim
              not-empty)))

(defn- submitted-space-id [request]
  (let [submitted (get-in request [:local :submitted])]
    (if (contains? submitted :space-id)
      (:space-id submitted)
      (get-in request [:destination :space-id]))))

(defn capture->command
  "The JSON body Smriti's /api/command accepts for a text-bearing capture.

   `client-request-id` is the capture id: Smriti deduplicates one User's
   submissions by it, so an automatic retry of this same body cannot create
   a second Entry. `space-id` is the snapshotted destination, including
   for Private. Both come from the submitted snapshot, which stays frozen
   across retries; a corrected failed message updates only its snapshot
   destination.

   `created-at` is the original occurred-at instant: Smriti parses an
   offset date-time as-is, so a note spoken near midnight keeps the day it
   happened rather than the day it was delivered. Returns nil when there is
   no final text or destination, because Smriti requires both."
  [request]
  (when-let [text (final-text request)]
    (when-let [space-id (some-> (submitted-space-id request) str str/trim not-empty)]
      (cond-> {"command/name" "journal/create-entry"
               "text" text
               "client-request-id" (str (:id request))
               "tags" ["shruti" "todo"]
               "space-id" space-id}
        (not (str/blank? (str (:occurred-at request))))
        (assoc "created-at" (:occurred-at request))))))

(defn- space-entry [space]
  (when-let [id (some-> (:id space) str not-empty)]
    {:id id
     :name (or (some-> (:name space) str) "")}))

(defn spaces-payload->discovery
  "Smriti's Space payload as the destination UI consumes it.

   Only stable ids and display names are kept; quick picks stay in the
   server's order and are limited to Spaces present in this same payload,
   so a stale cache can never point at a Space it does not list. An empty
   pick list is a real answer, never padded locally: which Spaces are
   pinned is Smriti's policy, not the plugin's."
  [payload {:keys [cached? auth-required?]}]
  (let [spaces (vec (keep space-entry (:spaces payload)))
        ids (into #{} (map :id) spaces)
        private-id (some-> (:privateSpaceId payload) str str/trim not-empty)
        picks (->> (:quickPicks payload)
                   (keep (fn [pick] (some-> (:id pick) str not-empty)))
                   (filter #(contains? ids %))
                   (take 3)
                   vec)]
    {:configured? true
     :spaces spaces
     :private-space-id (when (contains? ids private-id) private-id)
     :quick-picks picks
     :quick-picks-configured? (true? (:quickPicksConfigured payload))
     :stale? (boolean cached?)
     :auth-required? (boolean auth-required?)}))

(defn destination-id
  "Resolve the Private selection only from the server-identified Space."
  [model selected-id]
  (or selected-id (:private-space-id model)))

(defn discover-spaces!
  "Fetch the User's current Spaces and ordered quick picks through the
   credential-owning transport.

   Resolves `{:configured? true :spaces :quick-picks
   :quick-picks-configured? :stale? :auth-required?}`. A stale payload is
   served only by the native cache and is always labeled `:stale? true`;
   with no cache, or when the server returns no Space list, the promise
   rejects with a readable Error. Cached ids are for selection only and
   never authorize a write: Smriti rechecks membership on delivery."
  [system]
  (if-let [transport (:delivery-configuration system)]
    (-> (transport/fetch-spaces! transport spaces-path)
        (.then
         (fn [{:keys [body cached? auth-required? error]}]
           (if (and (map? body) (sequential? (:spaces body)))
             (spaces-payload->discovery body
                                        {:cached? cached?
                                         :auth-required? auth-required?})
             (throw (ex-info (or (:message error)
                                 "Smriti returned no Space list.")
                             {:code :spaces-unavailable}))))))
    (js/Promise.reject
     (js/Error. "The Smriti connection is not configured."))))

(defn create
  "A transport that posts commands to the Smriti server at `server-url`. The
   `/api/command` path is appended here, so callers only deal with a host."
  [server-url]
  (transport/create (endpoint-url server-url) capture->command))
