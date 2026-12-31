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
	for _, text := range []string{"", "junk", `<body><DayNightEvent><status>day</status></DayNightEvent></body>`} {
		if _, ok := parseSeen(text); ok {
			t.Errorf("%q is no alarm", text)
		}
	}
}
