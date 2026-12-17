-- DEV-022: patient registration, duplicate check, transliterated and fuzzy search (EC-01 to EC-06).

-- Trigram similarity for fuzzy name search. pg_trgm is a "trusted" extension: the database owner may create it.
CREATE EXTENSION IF NOT EXISTS pg_trgm;

-- A sound-alike key for Indian names written in English letters or Devanagari, so that
-- "वानखडे", "Wankhede" and "Wanhkede" meet, and "Deshmukh Sunita" meets "Sunita Deshmukh".
--   1. Devanagari → English letters (consonants carry an "a" unless a vowel sign or virama follows).
--   2. Spelling variants folded: w→v, z→j, q→k, x→ks, f→ph, aspirates (kh, gh, ch, jh, th, dh, ph, bh) lose the h,
--      sh/ss→s, "dny"/"gny"/"jny" (ज्ञ) → jn, doubled letters → one.
--   3. Each word keeps its first letter and then only consonants (vowel spellings vary most: Pooja/Puja, Wanjari/Vanjaree).
--   4. Words sorted, so the order of first name and surname does not matter.
-- IMMUTABLE so it can fill a stored generated column. Tested by PatientNameKeyIT with real name pairs.
CREATE FUNCTION amracare_name_key(name text) RETURNS text
LANGUAGE plpgsql IMMUTABLE PARALLEL SAFE STRICT AS $$
DECLARE
  c text;
  latin text := '';
  pending_a boolean := false;   -- a consonant was written and its inherent "a" is still open
  cons constant jsonb := '{"क":"k","ख":"kh","ग":"g","घ":"gh","ङ":"n","च":"ch","छ":"chh","ज":"j","झ":"jh","ञ":"n",
    "ट":"t","ठ":"th","ड":"d","ढ":"dh","ण":"n","त":"t","थ":"th","द":"d","ध":"dh","न":"n","प":"p","फ":"ph","ब":"b",
    "भ":"bh","म":"m","य":"y","र":"r","ल":"l","ळ":"l","व":"v","श":"sh","ष":"sh","स":"s","ह":"h","क़":"k","ख़":"kh",
    "ग़":"g","ज़":"z","ड़":"r","ढ़":"rh","फ़":"f","य़":"y"}';
  vowels constant jsonb := '{"अ":"a","आ":"aa","इ":"i","ई":"ee","उ":"u","ऊ":"oo","ऋ":"ru","ए":"e","ऐ":"ai","ओ":"o",
    "औ":"au","ऑ":"o","ऍ":"e"}';
  signs constant jsonb := '{"ा":"aa","ि":"i","ी":"ee","ु":"u","ू":"oo","ृ":"ru","े":"e","ै":"ai","ो":"o","ौ":"au",
    "ॉ":"o","ॅ":"e"}';
  w text;
  words text[] := '{}';
  k text;
BEGIN
  -- 1. Devanagari to English letters, one character at a time (names are short).
  FOREACH c IN ARRAY regexp_split_to_array(lower(name), '') LOOP
    IF cons ? c THEN
      IF pending_a THEN latin := latin || 'a'; END IF;
      latin := latin || (cons ->> c);
      pending_a := true;
    ELSIF signs ? c THEN
      latin := latin || (signs ->> c);
      pending_a := false;
    ELSIF c = '्' THEN                                  -- virama: no vowel after this consonant
      pending_a := false;
    ELSIF c = '़' THEN                                  -- nukta: already folded into the consonant
      NULL;
    ELSIF c IN ('ं', 'ँ') THEN                          -- anusvara, chandrabindu
      IF pending_a THEN latin := latin || 'a'; pending_a := false; END IF;
      latin := latin || 'n';
    ELSIF c = 'ः' THEN
      IF pending_a THEN latin := latin || 'a'; pending_a := false; END IF;
      latin := latin || 'h';
    ELSIF vowels ? c THEN
      IF pending_a THEN latin := latin || 'a'; pending_a := false; END IF;
      latin := latin || (vowels ->> c);
    ELSE
      pending_a := false;                               -- the inherent "a" is silent at the end of a word
      latin := latin || c;
    END IF;
  END LOOP;

  -- 2 and 3, word by word.
  FOREACH w IN ARRAY regexp_split_to_array(regexp_replace(latin, '[^a-z]+', ' ', 'g'), ' ') LOOP
    CONTINUE WHEN w = '';
    k := w;
    k := regexp_replace(k, '(d|g|j)ny', 'jn', 'g');
    k := replace(k, 'x', 'ks');
    k := replace(k, 'q', 'k');
    k := replace(k, 'w', 'v');
    k := replace(k, 'z', 'j');
    k := replace(k, 'f', 'ph');
    k := regexp_replace(k, '([kgcjtdpb])h', '\1', 'g');   -- aspirates
    k := replace(k, 'sh', 's');
    k := regexp_replace(k, '(.)\1+', '\1', 'g');           -- doubled letters
    k := substr(k, 1, 1) || regexp_replace(substr(k, 2), '[aeiouy]', '', 'g');
    k := regexp_replace(k, '(.)\1+', '\1', 'g');           -- doubles that appear once vowels are gone
    words := words || k;
  END LOOP;
  RETURN coalesce((SELECT string_agg(x, ' ' ORDER BY x) FROM unnest(words) x), '');
END
$$;

ALTER TABLE patient
  ADD COLUMN sex                    text CHECK (sex IN ('MALE', 'FEMALE', 'OTHER', 'UNKNOWN')),
  ADD COLUMN birth_date             date,
  ADD COLUMN birth_date_estimated   boolean NOT NULL DEFAULT false,   -- EC-05: only the age was known
  ADD COLUMN phone_relation         text CHECK (phone_relation IN ('SELF', 'PARENT', 'SPOUSE', 'CHILD', 'RELATIVE', 'OTHER')),
  ADD COLUMN preferred_language     text NOT NULL DEFAULT 'mr' CHECK (preferred_language IN ('en', 'mr', 'hi')),
  ADD COLUMN locality               text,                              -- area or village: tells namesakes apart
  ADD COLUMN unknown                boolean NOT NULL DEFAULT false,   -- EC-04: unconscious, no name yet
  ADD COLUMN newborn_of             uuid REFERENCES patient(id),      -- EC-06: "Baby of <mother>"
  ADD COLUMN merged_into            uuid REFERENCES patient(id),      -- EC-02: same person as; reversible
  ADD COLUMN merged_at              timestamptz,
  ADD COLUMN registered_facility_id uuid REFERENCES facility(id),
  ADD COLUMN updated_at             timestamptz NOT NULL DEFAULT now(),
  ADD COLUMN version                int NOT NULL DEFAULT 0,
  ADD COLUMN name_key               text GENERATED ALWAYS AS (amracare_name_key(full_name)) STORED,
  ADD CONSTRAINT patient_not_merged_into_itself CHECK (merged_into IS NULL OR merged_into <> id);

CREATE INDEX patient_phone ON patient (tenant_id, phone) WHERE phone IS NOT NULL;
CREATE INDEX patient_name_key_trgm ON patient USING gin (name_key gin_trgm_ops);
CREATE INDEX patient_newborn_of ON patient (newborn_of) WHERE newborn_of IS NOT NULL;

-- EC-01 in the patient app: a signed-in patient sees every record, in every AmraCare hospital, that carries the
-- mobile number they proved with a one-time code (family members sharing the phone included). The backend sets
-- app.patient_phone only from a verified patient token, in a read-only transaction (patient.PatientRecords).
-- These policies only ADD rows to SELECT; inserts and updates still need app.tenant_id.
CREATE POLICY patient_by_verified_phone ON patient FOR SELECT
  USING (phone IS NOT NULL AND phone = nullif(current_setting('app.patient_phone', true), ''));
CREATE POLICY tenant_of_verified_phone ON tenant FOR SELECT
  USING (id IN (SELECT p.tenant_id FROM patient p
                 WHERE p.phone = nullif(current_setting('app.patient_phone', true), '')));
