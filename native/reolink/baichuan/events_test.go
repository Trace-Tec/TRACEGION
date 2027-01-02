package baichuan

import "testing"

func TestParseSeen(t *testing.T) {
	event := func(status, kinds string) string {
		return `<?xml version="1.0" encoding="UTF-8" ?><body><AlarmEventList version="1.1"><AlarmEvent version="1.1"><channelId>0</channelId><status>` + status + `</status>` + kinds + `<recording>0</recording></AlarmEvent></AlarmEventList></body>`
	}
	for text, want := range map[string]Seen{
		event("none", "<AItype>none</AItype>"):           {},
		event("MD", ""):                                  {Motion: true},
		event("MD", "<AItype>people</AItype>"):           {Person: true, Motion: true},
		event("none", "<AItype>dog_cat</AItype>"):        {Animal: true},
		event("none", "<AItype>vehicle,people</AItype>"): {Person: true, Vehicle: true},
		event("visitor", "<AItype>none</AItype>"):        {Visitor: true},
	} {
		if got, ok := parseSeen(text); !ok || got != want {
			t.Errorf("%s: %+v %v", text, got, ok)
		}
	}
	// As others write it.
	if got, ok := parseSeen(`<body><AlarmEvent><status>MD,AI</status><aiType>person</aiType></AlarmEvent></body>`); !ok || got != (Seen{Person: true, Motion: true}) {
		t.Errorf("%+v %v", got, ok)
	}
	for _, text := range []string{"", "junk", `<body><DayNightEvent><status>day</status></DayNightEvent></body>`} {
		if _, ok := parseSeen(text); ok {
			t.Errorf("%q is no alarm", text)
		}
	}
}

// What a camera tells by itself can come in the old way after a login with AES.
func TestOldWayAfterAES(t *testing.T) {
	text, key := []byte(`<?xml version="1.0" ?><body><AlarmEvent><status>MD</status></AlarmEvent></body>`), DeriveAESKey("nonce", "password")
	for name, sent := range map[string][]byte{"aes": aesCFB(text, key, true), "old": BCXOR(7, text), "plain": text} {
		if got := decryptXML(7, sent, EncryptionAES, key, true); string(got) != string(text) {
			t.Errorf("%s: %q", name, got)
		}
	}
}
