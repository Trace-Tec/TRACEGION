package baichuan

import (
	"bytes"
	"context"
	"encoding/binary"
	"encoding/xml"
	"errors"
	"fmt"
	"sort"
	"strings"
	"time"
)

// What the camera has kept on its memory card. Added for this launcher; not part of reolinkproxy. The messages are as
// in reolink_aio (MIT) and @apocaliss92/nodelink-js (MIT). All times are the camera's own clock, without a time zone.

const (
	msgIDFilesOpen, msgIDFilesNext, msgIDFilesClose    = 14, 15, 16
	msgIDIdentity                                      = 114
	msgIDCut, msgIDCutStop                             = 143, 144
	msgIDEventsOpen, msgIDEventsNext, msgIDEventsClose = 272, 273, 274

	eventKinds = "md, pir, io, people, face, vehicle, dog_cat, visitor, other, package, cry, crossline, intrusion, loitering, legacy, loss"
	fileKinds  = "manual, sched, io, md, people, face, vehicle, dog_cat, visitor, other, package, crossline, intrusion, loitering, legacy, loss"
)

// Event is something the camera saw while it was recording.
type Event struct {
	From, To time.Time
	Kind     string // the camera's own words, "people, md" for one
}

type cardTime struct {
	Year   int `xml:"year"`
	Month  int `xml:"month"`
	Day    int `xml:"day"`
	Hour   int `xml:"hour"`
	Minute int `xml:"minute"`
	Second int `xml:"second"`
}

func (t *cardTime) time() (time.Time, bool) {
	if t == nil || t.Year < 2000 || t.Month < 1 || t.Month > 12 || t.Day < 1 {
		return time.Time{}, false
	}
	return time.Date(t.Year, time.Month(t.Month), t.Day, t.Hour, t.Minute, t.Second, 0, time.UTC), true
}

type cardItem struct {
	Alarm  string    `xml:"alarmType"`
	Record string    `xml:"recordType"`
	Start  *cardTime `xml:"startTime"`
	End    *cardTime `xml:"endTime"`
}

func span(from, to time.Time) string {
	one := func(name string, t time.Time) string {
		return fmt.Sprintf("<%s><year>%d</year><month>%d</month><day>%d</day><hour>%d</hour><minute>%d</minute><second>%d</second></%s>",
			name, t.Year(), int(t.Month()), t.Day(), t.Hour(), t.Minute(), t.Second(), name)
	}
	return one("startTime", from) + one("endTime", to)
}

func (c *Client) ask(ctx context.Context, id uint32, channel uint8, body string) (*Message, error) {
	return c.sendRequest(ctx, request{
		MsgID: id, ChannelID: channel, Class: classModernWithOffset,
		Extension: channelExtension(channel, ""), Body: []byte(xml.Header + "<body>" + body + "</body>"),
	})
}

// uid is the camera's number as it wants it repeated, or nothing when it doesn't say.
func (c *Client) uid(ctx context.Context) string {
	c.uidOnce.Do(func() {
		uctx, cancel := context.WithTimeout(ctx, 2*time.Second)
		defer cancel()
		if msg, err := c.sendRequest(uctx, request{MsgID: msgIDIdentity, Class: classModernWithOffset}); err == nil {
			if id := tag(msg.XML, "uid"); id != "" && !strings.ContainsAny(id, "<>&") {
				c.uidXML = "<uid>" + id + "</uid>"
			}
		}
	})
	return c.uidXML
}

// Events tells what the camera saw on the day of day, the last first.
func (c *Client) Events(ctx context.Context, channel uint8, day time.Time) ([]Event, error) {
	if err := c.Login(ctx); err != nil {
		return nil, err
	}
	from := time.Date(day.Year(), day.Month(), day.Day(), 0, 0, 0, 0, time.UTC)
	return c.eventsFrom(ctx, channel, from)
}

// eventsFrom is Events from some time of the day until its end.
func (c *Client) eventsFrom(ctx context.Context, channel uint8, from time.Time) ([]Event, error) {
	to := time.Date(from.Year(), from.Month(), from.Day(), 23, 59, 59, 0, time.UTC) // a search past midnight finds nothing
	out, err := c.search(ctx, channel, msgIDEventsOpen, "fileHandle",
		fmt.Sprintf(`<findAlarmVideo version="1.1"><channelId>%d</channelId>%s<logicChnBitmap>255</logicChnBitmap><streamType>0</streamType><notSearchVideo>0</notSearchVideo>%s<alarmType>%s</alarmType></findAlarmVideo>`, channel, c.uid(ctx), span(from, to), eventKinds),
		`<findAlarmVideo version="1.1"><channelId>%d</channelId><fileHandle>%s</fileHandle></findAlarmVideo>`)
	var refused *StatusError
	if err != nil && !errors.As(err, &refused) && !errors.Is(err, errNoHandle) {
		return nil, err
	}
	if err != nil { // an older camera: its files say what each was recorded for
		out, err = c.search(ctx, channel, msgIDFilesOpen, "handle",
			fmt.Sprintf(`<FileInfoList version="1.1"><FileInfo>%s<searchAITrack>1</searchAITrack><channelId>%d</channelId><logicChnBitmap>255</logicChnBitmap><streamType>mainStream</streamType><recordType>%s</recordType>%s</FileInfo></FileInfoList>`, c.uid(ctx), channel, fileKinds, span(from, to)),
			`<FileInfoList version="1.1"><FileInfo><channelId>%d</channelId>`+c.uid(ctx)+`<searchAITrack>1</searchAITrack><handle>%s</handle></FileInfo></FileInfoList>`)
		if err != nil {
			return nil, err
		}
	}
	sort.SliceStable(out, func(i, j int) bool { return out[i].From.After(out[j].From) })
	return out, nil
}

var errNoHandle = errors.New("the camera opened no search")

// search opens a search, reads its pages and always closes it: a camera keeps only a few open.
func (c *Client) search(ctx context.Context, channel uint8, open uint32, handle, first, more string) (out []Event, err error) {
	msg, err := c.ask(ctx, open, channel, first)
	if err != nil {
		return nil, err
	}
	number := tag(msg.XML, handle)
	if number == "" {
		return nil, errNoHandle
	}
	next := fmt.Sprintf(more, channel, number)
	defer func() {
		cctx, cancel := context.WithTimeout(context.Background(), time.Second)
		defer cancel()
		_, _ = c.ask(cctx, open+2, channel, next)
	}()
	for range 100 {
		msg, err := c.ask(ctx, open+1, channel, next)
		if err != nil { // some say there is no more with a refusal
			var refused *StatusError
			if errors.As(err, &refused) {
				return out, nil
			}
			return out, err
		}
		found := parseCard(msg.XML)
		out = append(out, found...)
		if len(found) == 0 || tag(msg.XML, "bFinished") == "1" {
			break
		}
	}
	return out, nil
}

func parseCard(text string) (out []Event) {
	d := xml.NewDecoder(strings.NewReader(strings.TrimRight(text, "\x00")))
	for {
		token, err := d.Token()
		if err != nil {
			return out
		}
		start, ok := token.(xml.StartElement)
		if !ok || start.Name.Local != "alarmVideo" && start.Name.Local != "FileInfo" {
			continue
		}
		var item cardItem
		if d.DecodeElement(&item, &start) != nil {
			return out
		}
		from, ok := item.Start.time()
		if !ok {
			continue
		}
		to, ok := item.End.time()
		if !ok || to.Before(from) {
			to = from
		}
		out = append(out, Event{From: from, To: to, Kind: item.Alarm + item.Record})
	}
}

// Clip sends what was recorded between from and to, as fast as it is taken. It ends by itself; stop ends it before.
func (c *Client) Clip(ctx context.Context, channel uint8, from, to time.Time, high bool) (packets <-chan MediaPacket, stop func(), err error) {
	if err := c.Login(ctx); err != nil {
		return nil, nil, err
	}
	stream, sub := "subStream", 1
	if high {
		stream, sub = "mainStream", 0
	}
	in, done := make(chan *Message, 16), make(chan struct{})
	c.subMu.Lock()
	c.cut, c.cutDone, c.cutAnswered = in, done, false
	c.subMu.Unlock()
	end := func() {
		c.subMu.Lock()
		if c.cut == in {
			c.cut, c.cutDone = nil, nil
			close(done)
		}
		c.subMu.Unlock()
	}
	if _, err := c.ask(ctx, msgIDCut, channel, fmt.Sprintf(`<FileInfoList version="1.1"><FileInfo>%s<logicChnBitmap>255</logicChnBitmap><channelId>%d</channelId><supportSub>%d</supportSub><streamType>%s</streamType>%s</FileInfo></FileInfoList>`,
		c.uid(ctx), channel, sub, stream, span(from, to))); err != nil {
		end()
		return nil, nil, err
	}
	out := make(chan MediaPacket, 300) // some ten seconds; the camera waits while it is full
	go func() {
		defer close(out)
		var parser MediaParser
		for {
			select {
			case msg := <-in:
				if len(msg.Payload) == 0 || !msg.Binary {
					if msg.Header.BodyLen == 0 || msg.Header.ResponseCode == 201 {
						return // the end
					}
					continue
				}
				for data := msg.Payload; ; data = nil {
					found, err := parser.Append(data)
					for _, p := range found {
						select {
						case out <- p:
						case <-done:
							return
						case <-c.closed:
							return
						}
					}
					if err == nil || !parser.resync() {
						break
					}
				}
			case <-time.After(6 * time.Second):
				return
			case <-done:
				return
			case <-c.closed:
				return
			}
		}
	}()
	return out, func() {
		end()
		sctx, cancel := context.WithTimeout(context.Background(), time.Second)
		defer cancel()
		_, _ = c.ask(sctx, msgIDCutStop, channel, "")
	}, nil
}

// toCut hands a piece of a recording over, and waits for its place: unlike live video, none may be left out.
// False for the answer to the request.
func (c *Client) toCut(msg *Message) bool {
	c.subMu.Lock()
	in, done, answered := c.cut, c.cutDone, c.cutAnswered
	c.cutAnswered = true
	c.subMu.Unlock()
	if in == nil || !answered {
		return answered
	}
	select {
	case in <- msg:
	case <-done:
	case <-c.closed:
	}
	return true
}

// resync leaves out what isn't a packet, up to the next one. False when there is none yet.
func (p *MediaParser) resync() bool {
	rest := p.buf.Bytes()
	best := -1
	for _, magic := range []uint32{bcmediaInfoV1, bcmediaInfoV2, bcmediaIFrameMin, bcmediaPFrameMin, bcmediaAAC, bcmediaADPCM} {
		if len(rest) < 2 {
			break
		}
		if at := bytes.Index(rest[1:], binary.LittleEndian.AppendUint32(nil, magic)); at >= 0 && (best < 0 || at+1 < best) {
			best = at + 1
		}
	}
	if best < 0 {
		if len(rest) > 3 { // a packet may begin in the last bytes
			p.buf.Next(len(rest) - 3)
		}
		return false
	}
	p.buf.Next(best)
	return true
}
