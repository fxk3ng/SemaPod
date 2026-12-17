# ADR-024: Speaker recognition on the phone, and who hosts an episode

**Status:** accepted (Felix, 2026-12-11: bundle the diarizer in the APK, keep voices out of the backup, make it an AI setting) · **Relates to:** ADR-002, ADR-021, PLAN S3-03/S3-04, CLAUDE.md rules 1–3

## Context
- **Asked (Felix, 2026-12-11):**
  - "build speaker naming and speaker features next";
  - "some podcasts have multiple rolling hosts, sometimes two hosts at the same time", so "a quick llm check for the episodes definite hosts";
  - "make this diarization optional to be enabled through the ai settings menu".
- **No OS diarization API** (ADR-002). The bundled path measured in S0-02: sherpa-onnx with pyannote segmentation-3.0 and the CAM++ embedding, clustering threshold 1.0. On the first 600 s of two AMI meetings: DER 0.159 and 0.136, RTF ≈ 0.13, peak RSS 420–480 MB.
- **Memory grows with length** when a whole episode goes in at once: all samples as floats (230 MB per hour) plus the segmentation's per-frame output and every embedding for the clustering.
- **Voiceprints are biometric data.** CLAUDE.md rule 1 keeps them on the phone. The backup zip is a file the listener moves elsewhere.

## Decisions

### 1. The diarizer ships in the APK (Felix)
- **What:** the sherpa-onnx 2.0.3 AAR's classes and its `arm64-v8a` JNI libraries (`libsherpa-onnx-jni.so`, `libonnxruntime.so`), pyannote segmentation-3.0 (ONNX, 6.0 MB) and CAM++ VoxCeleb (ONNX, 29.6 MB).
- **How:** fetched by the build with pinned SHA-256s (`VerifiedDownloadTask`), unpacked by `ExtractTask` / `PlaceFileTask` into generated source folders. Nothing is committed.
- **Licences:** Apache-2.0 (sherpa-onnx, CAM++), MIT (ONNX Runtime, pyannote). Texts in `assets/licenses/SPEAKERS-NOTICE.txt` and `APACHE-2.0.txt`, listed under Settings → About. `docs/THIRD_PARTY.md` has the rows.
- **Other ABIs:** no library, so `supports()` is false. DIARIZE then records "none" and the episode has no speakers. Nothing fails.
- **Rejected:** download on first use (Play Asset Delivery or the model downloader). It keeps the APK smaller, but Felix chose the simpler build.

### 2. Ten-minute pieces, linked by voice
- **Pieces:** `SherpaDiarizer` cuts the episode into equal pieces of at most 10 min (`ChunkLinker.pieces`: 21 min → 3 × 7 min, so there's no short tail). With VAD regions, pieces without speech are skipped.
- **Per piece:** sherpa's diarization (threshold 0.5 since S5-59, before 1.0; min on 0.3 s, min off 0.5 s). Each local speaker gets one CAM++ embedding from its longest turns (each ≥ 0.5 s, up to 60 s in total).
- **Linking (`ChunkLinker`, `LinkTuning`):**
  1. **One voice split in two:** speakers of one piece whose voices are on average ≥ 0.75 alike become one (S5-59; before, one similar pair was enough). Only speakers with ≥ 15 s of speech take part.
  2. **Short speakers stay out of the clustering:** speakers with < 15 s of speech in their piece have embeddings too noisy to cluster on.
  3. **Clustering:** greedy average-linkage on cosine similarity of the rest, merging while ≥ 0.5. Two speakers of the same piece are never merged. With a known speaker count (`expected`), merging goes on down to 0.25.
  4. **Refinement:** each piece's speakers are assigned one-to-one to the episode's speech-weighted voices with the best total similarity (exhaustive for ≤ 8 speakers), up to 5 rounds.
  5. **Short speakers rejoin:** each joins the episode speaker it sounds most like, if ≥ 0.25; otherwise it stays its own speaker.
  6. Speakers are numbered S1… by first appearance.
- **How the values were set (AMI, cached pieces, `DiarizerEvalTest` sweep):**
  - **Cross-piece similarities:** same voice 0.86–0.98, different voices ≤ 0.69, so any threshold from 0.4 to 0.6 gave the same DER.
  - **Within a piece:** the one voice the diarizer split scored ≈ 0.80; different people scored ≤ 0.62, so 0.75 sits in the gap. That rests on one example: re-check on podcasts (DT-067).
  - **Short-speaker limit:** 15 s removed the stray extra speakers. 30 s also swallowed real speakers with 21 s and 24 s in a piece.
- **Set again on podcasts (S5-59, 2026-12-14).** On the Pixel, a host and a guest came out as one voice. Threshold 1.0 came from two meeting recordings, where voices differ by room and distance as well; people on good microphones are more alike.
  - **Data:** 10 minutes each from ten podcasts whose transcripts name or number the speakers (five German ones named by hand, one English one named, four numbered by the publisher's software). Same models, on a Mac, windows every 2.5 s. "Wrong" is the share of speech given to the wrong voice.

    | Rule | Right number of speakers | Wrong, mean |
    |---|---|---|
    | threshold 1.0 (before) | 6 of 10 | 11 % |
    | threshold 0.5, joined at ≥ 0.75 on average | 10 of 10 | 4 % |

  - **Similarities:** one person split in two 0.76–0.94, two people up to 0.71. Limits from 0.70 to 0.80 gave the same result.
  - **The rule was chosen on these ten shows.** As a check on recordings it was not chosen on: the first 10 minutes of six AMI meetings went from 10.2 % to 5.5 % wrong. The Pixel runs in PROGRESS (S5-59) used other episodes, too.
  - **Voices in passing:** a fine split also finds everybody a report quotes for a few seconds (15 voices in a 16-minute episode). Who speaks for less than 15 s in all and less than 5 % of the talk is "unknown" (`PassingVoices`), and the transcript shows no speaker there.
  - **Several analyses at once** take turns, one piece each.
- **Why pieces:** memory stays that of one 10-min piece, whatever the episode's length.
- **What limited quality before S5-59:** the clustering inside a piece (sherpa's threshold 1.0), not the linking. Moving the piece boundaries a little changed DER noticeably: ES2004b 0.183 with 10/10/10/9 min, 0.073 with 4 × 9.8 min.

### 3. Voices are encrypted on the phone and never backed up (Felix)
- **Where they go:** `DiarizeStage` hands the episode's voices (one CAM++ vector per speaker) to a `VoiceStore`.
  - The SEM artifact `diarize` holds only the turns.
  - `sem_speaker.embedding` stays null.
  - So voices are in neither the database nor the backup zip.
- **How they're stored:** `EncryptedVoices` writes `noBackupFilesDir/voices/<episode>.voices` with AES-256-GCM. The key lives in the Android Keystore (`semapod-voices`) and cannot be exported.
  - Android's auto-backup excludes `noBackupFilesDir`.
  - A file that can't be decrypted (for example after a restore to a new phone) reads as no voices.
- **When they're dropped:** switching the setting off and re-analysing deletes the episode's voices. Deleting a person (S3-03c) will wipe theirs.

### 4. Opt-in setting (Felix)
- **Setting:** "Recognise speakers" under Settings → On-device analysis, default **off**. The detail text says analyses take noticeably longer and that voices stay encrypted on this phone, outside the backup.
- **Hashing:** DIARIZE's input hash includes on or off, so switching re-runs the stage and the stages that read it.

### 5. Who hosts an episode: CAST (stage 4c, after PRINTS)
v2 (2026-12-11), after Felix's test episode: v1 asked Gemini Nano over the transcript's start and end. It took the person the episode was about for the guest and the guest for a host. v2 reads no transcript. Evidence in the published text decides; the model's answer is only one vote.
- **Inputs:** the feed's people (episode, else show), the author, the show's title, the episode title, the notes as plain text (HTML lines kept, ≤ 4000 chars), and the hosts of the show's last 10 analysed episodes. From the transcript, only its opening (first 90 s, S5-60): CAST waits for SOURCE, SYNC and ASR, and its input hash adds the presenters found there, only when there are some.
- **The model:** one prompt (`episode-cast` v2, ≤ 200 output tokens) over title and notes, answering `hosts`, `guests` and `mentioned`. A person the episode is about is `mentioned`; when unsure, `mentioned`. Names the material does not contain are dropped. The model only runs while the people panel or speaker recognition reads the cast.
- **A guest needs strong evidence**, or else two weak hints and the model's vote:
  - strong:
    - a feed guest;
    - in the title: a name after a connector ("mit", "with", "feat.", "zu Gast:", "Gäste:") at the start of a title segment, or a name before "zu Gast", "im Gespräch", "joins us";
    - the same cues in the notes;
  - weak hints:
    - the name is in the title;
    - addressed ("Hallo X");
    - introduced ("unser Gast", "spricht mit");
    - named in the notes;
  - the show's habit (S5-53): at least half of its newest 30 titles carry a different name in the same place, and this title carries the person there. Enough on its own unless the model calls the person `mentioned`, the text says the episode is about them, or it gives years of life. Without a model the name is shown only when Wikidata knows it.
  - Without a model, two weak hints are enough. With one, the model must also call the person a guest and not `mentioned`.
  - So "Elon Musk: Der Mann, der Twitter kaufte" and "Mein Streit mit Elon Musk" give no guest.
- **Hosts**, in this order:
  - the feed's hosts the notes credit ("Moderiert von", "Moderation:", "Hosts:", a signature after a sign-off or a thanks);
  - else the episode's own `podcast:person` hosts;
  - else, of a show-level list (rotating hosts), those named whom the model picks, then those named, then the regulars (≥ half of the recent episodes), then all;
  - in addition: a name in the show's title ("… mit Jule Zander"), a name sharing a word of more than 3 letters with the show's title, a credit or signature, or a regular named in the text;
  - the author's names only when the notes credit no one: a newsroom lists its whole desk as author;
  - with no host at all: the regulars;
  - **the opening (S5-60):** the show's name, then within 10 words "mit"/"with" and one or two full names, in the first 90 s ("Kettle, die Schlagzeilen des Tages mit Dana Amos und Tom Reed"). They replace hosts from the author, the show's list or habit; hosts the episode credits itself (its own feed entry, the notes) stay. Not for a strong guest, nor when the words between say someone is talked to ("spreche ich mit") or a guest follows ("… als Gast"). Shows that rotate presenters daily often name them nowhere else. A name the recognizer spells a letter or two off (same first name) takes the published spelling (feed, title, notes), else always the same of the spellings in the show's recent casts. In the developer's library: 6 of 48 analysed episodes, all of one such show, all right; none elsewhere.
  - Every case is tested: one host, no guest; several hosts, no guest; one host, several guests; several hosts, one guest; several of each; rotating hosts; a newsroom.
- **Names are cleaned:**
  - job titles before a name are dropped ("Bundesdigitalminister", "Analystin", "EU-Korrespondentin");
  - roles after it are dropped ("Executive Producer", "Host");
  - the text after a comma is cut;
  - credits are read one line at a time ("Moderation: X" followed by "Redaktionsschluss: …");
  - initials are kept ("Jan A. Korn").
- **The artifact `cast`** holds hosts, guests, and a `why` for each name ("feed, credited", "show name", "strong: title", "weak: 2 hints"…).
- **Where it's used:** `PeopleRepository` applies it. Without an analysis, or with one from an older CAST version, it asks `CastReader` itself, so the episode page and the analysis follow the same rules (S5-53). The episode's people are the cast; a weakly sourced name becomes `PersonSource.CAST`. Show hosts it leaves out are removed unless the listener picked their match.
- **Speaker naming (S3-03c)** will use the same cast for host and guest roles.
- **Checked:** a rules-only run over 470 episodes (the newest 5 of each show in the developer's library, run on the Mac, not committed) gave clean names, and guests only where the title or notes say so.

### 6. Who each speaker is: NAMES (stage 7a, after MERGE; S3-03c)
- **Evidence:** each piece is a weighted vote that a diarized speaker is a person of the cast or of the show's voice book:
  - **publisher:** the publisher's transcript labels the speaker (1.0). Read from the words, so NAMES never takes its own earlier output for the publisher's;
  - **introduction:** "ich bin", "mein Name ist", "I'm", "my name is"; "hier ist" and "this is" only where the turn starts (0.9);
  - **voice:** the show's voice book. Cosine ≥ 0.6 and at least 0.08 ahead of the next person gives 0.5, rising to 1.0 at 0.85. Only prints from other episodes count: an episode never confirms itself;
  - **addressed:** a name at the end of the turn before, or at the start of the turn after (0.2 each, up to 0.6). Saying a name outside an introduction counts against being that person (−0.15 each, down to −0.6);
  - **opening:** whoever welcomes the listeners in the first 4 min is a host: 0.5 with one host in the cast, 0.25 for each of several. They also get −0.5 against each guest. If they name the only guest there and the episode has two main speakers, the other one is that guest (0.6, S5-59): a show may list two hosts of whom one asks the questions.
  - **role wording (S5-60):** one host and one guest in the cast, two main speakers: who says "mein Gast ist", "spreche ich heute mit" in the first 4 min is the host, who says "danke für die Einladung" the guest (0.6 each). The name needn't be heard; transcripts misspell guests.
- **Names in the transcript:**
  - a full name always counts;
  - a first or last name alone counts only if no other person shares it and it is not a word of the show's title;
  - one letter off is allowed from 5 letters, two from 8: the recogniser's spelling.
- **Assignment:**
  - one name per speaker and one speaker per name, highest score first, from 0.5;
  - a name two speakers score within 0.15 of each other stays unassigned;
  - speakers under 8 s of speech get only the publisher's name;
  - last rule: when exactly one main speaker (≥ 10 % of the talk) and one person of the cast are left, and the cast is as large as the main speakers, they belong together (0.55);
  - no evidence, no name: a wrong name is worse than "Speaker 2". Every mix of one or several hosts with no, one or several guests is tested.
- **No language model here (for now):**
  - the rules give evidence that can be checked, and the cast already carries the model's vote;
  - Gemini Nano's errors on the cast (§5) argue against letting it map voices to names unchecked;
  - PLAN S3-03 said "LLM introduction detection"; a model may later propose names that these gates check.
- **Output:**
  - the names become the speakers' labels (transcript, clips);
  - the artifact `names` keeps name, role (from the cast), source and score for each speaker, for the confirm screen (S3-03d).
- **Voice book (per show, `noBackupFilesDir/voicebook/<podcastId>.book`, AES-GCM under the §3 Keystore key):**
  - a speaker named surely (score ≥ 0.85) with ≥ 30 s of speech teaches the book their voice;
  - at most 6 prints per person (the least typical goes first) and 40 people per show (the one learned longest ago goes first);
  - re-analysing an episode replaces what it taught;
  - unsubscribing deletes the show's book;
  - Settings → "Learned voices" (S3-03d) lists everyone the books know. Deleting one person wipes them from every book and from the voices of every episode where a speaker carries their name; "Forget all" deletes every book and every episode's voices.
- **The listener's names (S3-03d):**
  - tapping a speaker's name in the transcript confirms it, picks another person (the cast, then the show's voice book), takes a typed name, leaves the speaker unnamed, or hands the decision back;
  - a name below the sure score (0.85) carries a question mark until then;
  - a choice comes before all evidence, is sure, and teaches the book. If the voice had been taken for someone else, that person's prints that sound like it (cosine ≥ 0.6) go;
  - two speakers may get one name: the diarizer had split the person;
  - choices are the artifact `names_user`, tied to up to 5 moments of the episode, not to the diarizer's ids, and "analyse again" keeps them;
  - with speaker recognition off they still name, but teach nothing.
- **Thresholds** are first values from the AMI work (§2) and synthetic tests. They are not tuned across real episodes yet: DT-069.

## Results (Pixel 10 Pro, AMI Mix-Headset, whole meetings, 2 threads)

**As shipped** (equal pieces of ≤ 10 min, the linking above):

| Meeting (length, pieces) | DER | Miss | FA | Confusion | Speakers found/true | RTF | Peak RSS of the process |
|---|---|---|---|---|---|---|---|
| IS1009a (14.0 min, 2 × 7.0) | 0.156 | 0.050 | 0.034 | 0.072 | 5/4 | 0.22 | 651 MB |
| TS3003a (25.1 min, 3 × 8.4) | 0.118 | 0.079 | 0.018 | 0.021 | 3/4 | 0.23 | 651 MB |
| ES2004b (39.1 min, 4 × 9.8) | 0.072 | 0.028 | 0.023 | 0.021 | 4/4 | 0.30 | 700 MB |

Mean DER 0.115. Peak RSS is `VmHWM` of the test process, read after each meeting, so it only grows. It covers models, ONNX Runtime and one piece. On TS3003a, a speaker with little speech goes to another voice.

**On the way there** (fixed pieces of 10 min, then the remainder; no same-voice merge, no short-speaker rule):

| Meeting | Fixed 10-min pieces | Fixed 3-min pieces | Whole file in one pass |
|---|---|---|---|
| IS1009a | 0.124 (conf 0.042), 4/4 | 0.242 (conf 0.162), 4/4 | 0.126 (conf 0.044), 5/4 |
| TS3003a | 0.116 (conf 0.019), 4/4 | 0.120 (conf 0.024), 4/4 | 0.119 (conf 0.023), 4/4 |
| ES2004b | 0.183 (conf 0.133), 7/4 | 0.206 (conf 0.152), 7/4 | not run (39 min doesn't fit the test app's 256 MB heap as one array) |

Mean of the fixed 10-min run: 0.141. Pieces cost nothing against the whole file on the two meetings where both ran. How the pieces fall matters more than the linking (§2).

**Caveats:**
- AMI is meeting audio with overlap and far-field mixing. Studio podcasts should do better, but that isn't measured (DT-067).
- Three meetings are a small sample, so the IS1009a/ES2004b swing shows how noisy single results are.
- Battery and heat for whole episodes are not measured (DT-067).

## Consequences
- **APK size:** the debug APK grew from 107.0 MB to 165.6 MB (+58.6 MB). Of that, the two native libraries are 27.6 MB stored uncompressed and the models 32.9 MB compressed (35.6 MB raw). Arm64 only.
- **Running cost:** with the setting on, an analysed hour costs about 13–18 min on two cores (RTF 0.22–0.30 on AMI), with ≈ 0.7 GB resident while it runs. Not measured on podcasts.
- **What's next:**
  - S3-03c: speaker names (publisher labels → voiceprint match → self-introductions → model mapping) and the per-show voiceprint library, under the same storage rules.
  - S3-03d: confirm or correct names.
  - S3-04: talk time, speaker filter, search by person.
