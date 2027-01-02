// A stand-in Reolink camera for tests: it speaks the camera's side of the protocol and plays files made with ffmpeg, so
// the app can be tried without anyone's camera, address or password. The app never holds it.
//
//	go run ./testcam -dir media
//
// media holds main.h264 or main.h265, sub.h264 and sound.aac (ADTS). The login is admin / test-password.
package main

import (
	"bytes"
	"crypto/aes"
	"crypto/cipher"
	"encoding/binary"
	"flag"
	"fmt"
	"image"
	"image/color"
	"image/draw"
	"image/jpeg"
	"io"
	"log"
	"net"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"

	bc "monolith-reolink/baichuan"
)

const (
	user, password, nonce = "admin", "test-password", "9E6D1FCB9E69846D"
	fps                   = 15
	classOffset, classNew = 0x6414, 0x6614
)

// began: its card tells of times from here.
var began = time.Now()

type frame struct {
	key  bool
	data []byte
}

type clip struct {
	codec  string
	w, h   uint32
	frames []frame
}

// load splits an Annex B file with one slice a picture into pictures.
func load(path string, w, h uint32) clip {
	data, err := os.ReadFile(path)
	if err != nil {
		log.Fatal(err)
	}
	c := clip{codec: "H264", w: w, h: h}
	hevc := strings.HasSuffix(path, "265")
	if hevc {
		c.codec = "H265"
	}
	var pending []byte
	for _, nal := range bytes.Split(data, []byte{0, 0, 1})[1:] {
		nal = bytes.TrimRight(nal, "\x00")
		pending = append(append(pending, 0, 0, 0, 1), nal...)
		kind, picture, key := int(nal[0]&31), false, false
		if hevc {
			kind = int(nal[0] >> 1 & 63)
			picture, key = kind < 32, kind >= 16 && kind < 24
		} else {
			picture, key = kind == 1 || kind == 5, kind == 5
		}
		if picture {
			c.frames = append(c.frames, frame{key, pending})
			pending = nil
		}
	}
	return c
}

func loadSound(path string) (out [][]byte) {
	data, err := os.ReadFile(path)
	if err != nil {
		log.Fatal(err)
	}
	for len(data) > 7 {
		n := int(data[3]&3)<<11 | int(data[4])<<3 | int(data[5])>>5
		out, data = append(out, data[:n]), data[n:]
	}
	return out
}

func pad(b []byte) []byte {
	for len(b)%8 != 0 {
		b = append(b, 0)
	}
	return b
}

func video(c clip, f frame, us uint32) []byte {
	magic, extra := uint32(0x63643130), []byte(nil)
	if f.key {
		magic, extra = 0x63643030, binary.LittleEndian.AppendUint32(nil, uint32(time.Now().Unix()))
	}
	b := binary.LittleEndian.AppendUint32(nil, magic)
	b = append(b, c.codec...)
	b = binary.LittleEndian.AppendUint32(b, uint32(len(f.data)))
	b = binary.LittleEndian.AppendUint32(b, uint32(len(extra)))
	b = binary.LittleEndian.AppendUint32(b, us)
	b = append(b, 0, 0, 0, 0)
	return append(append(b, extra...), pad(append([]byte(nil), f.data...))...)
}

func sound(data []byte) []byte {
	b := binary.LittleEndian.AppendUint32(nil, 0x62773530)
	b = binary.LittleEndian.AppendUint16(b, uint16(len(data)))
	b = binary.LittleEndian.AppendUint16(b, uint16(len(data)))
	return append(b, pad(append([]byte(nil), data...))...)
}

type camera struct {
	main, sub, kept   clip
	sound             [][]byte
	slow              time.Duration
	refuse            int
	person, later     time.Duration
	old               bool
	full, drop, fixed bool
	blind             bool
	card              string
}

type conn struct {
	net.Conn
	mu  sync.Mutex
	key [16]byte
}

func (c *conn) send(id uint32, stream byte, num, code, class uint16, extension, body []byte) error {
	b := binary.LittleEndian.AppendUint32(nil, 0x0ABCDEF0)
	b = binary.LittleEndian.AppendUint32(b, id)
	b = binary.LittleEndian.AppendUint32(b, uint32(len(extension)+len(body)))
	b = append(b, 0, stream)
	b = binary.LittleEndian.AppendUint16(b, num)
	b = binary.LittleEndian.AppendUint16(b, code)
	b = binary.LittleEndian.AppendUint16(b, class)
	if class == classOffset {
		b = binary.LittleEndian.AppendUint32(b, uint32(len(extension)))
	}
	c.mu.Lock()
	defer c.mu.Unlock()
	_, err := c.Write(append(append(b, extension...), body...))
	return err
}

func (cam *camera) serve(raw net.Conn) {
	c := &conn{Conn: raw, key: bc.DeriveAESKey(nonce, password)}
	defer c.Close()
	talking, heard, shots := false, 0, 0
	day, page := time.Time{}, 0
	stops := map[byte]chan struct{}{}
	defer func() {
		for _, s := range stops {
			close(s)
		}
	}()
	for {
		h := make([]byte, 20)
		if _, err := io.ReadFull(c, h); err != nil {
			log.Print("disconnected")
			return
		}
		id, size, stream := binary.LittleEndian.Uint32(h[4:]), binary.LittleEndian.Uint32(h[8:]), h[13]
		num, class := binary.LittleEndian.Uint16(h[14:]), binary.LittleEndian.Uint16(h[18:])
		if class == classOffset {
			io.ReadFull(c, make([]byte, 4))
		}
		body := make([]byte, size)
		io.ReadFull(c, body)
		switch {
		case id == 93 && cam.old:
		case id == 1 && size == 0:
			xml := fmt.Sprintf(`<?xml version="1.0" encoding="UTF-8" ?><body><Encryption version="1.1"><type>md5</type><nonce>%s</nonce></Encryption></body>`, nonce)
			c.send(1, 0, num, 0xDD02, classNew, nil, bc.BCXOR(0, []byte(xml)))
		case id == 1:
			login := string(bc.BCXOR(0, body))
			if !strings.Contains(login, bc.MD5Modern(user+nonce)) || !strings.Contains(login, bc.MD5Modern(password+nonce)) {
				log.Print("wrong login")
				c.send(1, 0, num, 401, classOffset, nil, nil)
				continue
			}
			if cam.refuse != 0 {
				c.send(1, 0, num, uint16(cam.refuse), classOffset, nil, nil)
				continue
			}
			c.send(1, 0, num, 200, classOffset, nil, nil)
		case id == 3 && stream == 0 && cam.full:
			c.send(3, stream, num, 430, classOffset, nil, nil)
		case id == 3:
			c.send(3, stream, num, 200, classOffset, nil, nil)
			stops[stream] = make(chan struct{})
			log.Printf("plays stream %d", stream)
			go cam.play(c, stream, num, stops[stream])
		case id == 4:
			if s := stops[stream]; s != nil {
				close(s)
				delete(stops, stream)
			}
			log.Printf("stops stream %d", stream)
			c.send(4, stream, num, 200, classOffset, nil, nil)
		case id == 31:
			if cam.old && h[12] != 251 {
				c.send(31, stream, num, 400, classOffset, nil, nil)
				continue
			}
			if !cam.old {
				c.send(31, stream, num, 200, classOffset, nil, nil)
			}
			log.Print("is listened to")
			if cam.person > 0 {
				go func() {
					for _, sees := range []string{"MD", "people", "none"} {
						time.Sleep(cam.person)
						status, kind := "MD", "none"
						if sees != "MD" {
							kind = sees
						}
						if sees == "none" {
							status = "none"
						}
						lock := c.lock
						if cam.old {
							lock = func(text string) []byte { return bc.BCXOR(0, []byte(text)) }
						}
						c.send(33, 0, 0, 200, classOffset, nil, lock(`<?xml version="1.0" encoding="UTF-8" ?><body><AlarmEventList version="1.1"><AlarmEvent version="1.1"><channelId>0</channelId><status>`+status+`</status><AItype>`+kind+`</AItype></AlarmEvent></AlarmEventList></body>`))
					}
				}()
			}
		case id == 109:
			ext := c.lock(`<?xml version="1.0" encoding="UTF-8" ?><Extension version="1.1"><binaryData>1</binaryData><channelId>0</channelId></Extension>`)
			if cam.blind {
				c.send(109, stream, num, 400, classOffset, nil, nil)
				continue
			}
			now := shot(shots)
			shots++
			c.send(109, stream, num, 200, classOffset, nil, c.lock(fmt.Sprintf(`<?xml version="1.0" encoding="UTF-8" ?><body><Snap version="1.1"><channelId>0</channelId><pictureSize>%d</pictureSize></Snap></body>`, len(now))))
			for at := 0; at < len(now); at += 4000 {
				c.send(109, stream, num, 200, classOffset, ext, now[at:min(at+4000, len(now))])
			}
			if shots == 1 {
				log.Print("gives pictures")
			}
		case id == 263:
			command := open(c, body)
			log.Printf("alarm mode=%s on=%s", inside(command, "playMode"), inside(command, "onOff"))
			c.send(263, stream, num, map[bool]uint16{false: 200, true: 400}[cam.fixed], classOffset, nil, nil)
		case id == 10:
			c.send(10, stream, num, 200, classOffset, nil, c.lock(`<?xml version="1.0" encoding="UTF-8" ?><body><TalkAbility version="1.1"><duplexList><duplex>FDX</duplex></duplexList><audioStreamModeList><audioStreamMode>followVideoStream</audioStreamMode></audioStreamModeList><audioConfigList><audioConfig><priority>0</priority><audioType>adpcm</audioType><sampleRate>16000</sampleRate><samplePrecision>16</samplePrecision><lengthPerEncoder>1024</lengthPerEncoder><soundTrack>mono</soundTrack></audioConfig></audioConfigList></TalkAbility></body>`))
		case id == 201:
			talking, heard = !talking, 0
			if !talking { // the last talk was never ended
				c.send(201, stream, num, 422, classOffset, nil, nil)
				continue
			}
			log.Printf("is talked through at %s", inside(open(c, body), "sampleRate"))
			c.send(201, stream, num, 200, classOffset, nil, nil)
		case id == 202:
			if i := bytes.Index(body, []byte("01wb")); i < 0 || (len(body)-i)%528 != 0 {
				log.Printf("noise: %d bytes", len(body))
			} else {
				heard += (len(body) - i) / 528
			}
		case id == 11:
			if talking {
				log.Printf("heard %.1f s", float64(heard)*1025/16000)
			}
			talking = false
			c.send(11, stream, num, 200, classOffset, nil, nil)
		case id == 18:
			log.Printf("moves %s", unlock(c, body))
			c.send(18, stream, num, map[bool]uint16{false: 200, true: 400}[cam.fixed], classOffset, nil, nil)
		case id == 114:
			c.send(114, stream, num, 200, classOffset, nil, c.lock(`<?xml version="1.0" encoding="UTF-8" ?><body><Uid version="1.1"><uid>95270000TESTCAMERA</uid></Uid></body>`))
		case (id == 14 || id == 272) && cam.card == "none" || id == 272 && cam.card == "files":
			c.send(id, stream, num, 400, classOffset, nil, nil)
		case id == 14 || id == 272:
			asked := open(c, body)
			from, _ := inTime(asked, "startTime")
			to, _ := inTime(asked, "endTime")
			if from.YearDay() != to.YearDay() {
				log.Print("searched past midnight")
			}
			day, page = from, 0
			c.send(id, stream, num, 200, classOffset, nil, c.lock(`<?xml version="1.0" encoding="UTF-8" ?><body><findAlarmVideo version="1.1"><channelId>0</channelId><fileHandle>7</fileHandle><handle>7</handle></findAlarmVideo></body>`))
		case id == 15 || id == 273:
			list, finished := "", 1
			if page < 2 { // two pages of what was seen, a quarter of an hour apart, the last one five minutes ago
				finished = page
				for i := range 3 {
					at := began.Add(-5*time.Minute - time.Duration((1-page)*3+2-i)*15*time.Minute)
					if at.YearDay() != day.YearDay() {
						continue
					}
					kind := []string{"people, md", "md", "vehicle"}[(page*3+i)%3]
					if page == 1 && i == 2 {
						kind = "people"
					}
					if id == 15 {
						list += `<FileInfo><name>01` + at.Format("20060102150405") + `</name><recordType>` + kind + `</recordType>` + outTime("startTime", at) + outTime("endTime", at.Add(20*time.Second)) + `</FileInfo>`
					} else {
						list += `<alarmVideo><fileName>01` + at.Format("20060102150405") + `</fileName><alarmType>` + kind + `</alarmType>` + outTime("startTime", at) + outTime("endTime", at.Add(20*time.Second)) + `</alarmVideo>`
					}
				}
			}
			if at := began.Add(cam.later); page == 1 && cam.later > 0 && time.Now().After(at) && at.YearDay() == day.YearDay() && !at.Before(day) {
				list += `<alarmVideo><alarmType>people</alarmType>` + outTime("startTime", at) + outTime("endTime", at.Add(20*time.Second)) + `</alarmVideo>`
			}
			page++
			if id == 15 {
				list = `<FileInfoList version="1.1">` + list + `</FileInfoList>`
			} else {
				list = fmt.Sprintf(`<alarmVideoInfo version="1.1"><bFinished>%d</bFinished><alarmVideoList>%s</alarmVideoList></alarmVideoInfo>`, finished, list)
			}
			c.send(id, stream, num, 200, classOffset, nil, c.lock(`<?xml version="1.0" encoding="UTF-8" ?><body>`+list+`</body>`))
		case id == 16 || id == 274:
			log.Print("search closed")
			c.send(id, stream, num, 200, classOffset, nil, nil)
		case id == 143:
			asked := open(c, body)
			from, ok := inTime(asked, "startTime")
			to, ok2 := inTime(asked, "endTime")
			if !ok || !ok2 || !to.After(from) || cam.card == "none" {
				c.send(143, stream, num, 400, classOffset, nil, nil)
				continue
			}
			log.Printf("plays what it kept: %.0f s of %s", to.Sub(from).Seconds(), inside(asked, "streamType"))
			c.send(143, stream, num, 200, classOffset, nil, nil)
			stops[143] = make(chan struct{})
			go cam.replay(c, num, int(to.Sub(from).Seconds()), stops[143])
		case id == 144:
			if s := stops[143]; s != nil {
				close(s)
				delete(stops, 143)
			}
			log.Print("recording stopped")
			c.send(144, stream, num, 200, classOffset, nil, nil)
		case id == 80:
			c.send(80, stream, num, 200, classOffset, nil, c.lock(`<?xml version="1.0" encoding="UTF-8" ?><body><VersionInfo version="1.1"><name>Front Door</name><type>E1</type></VersionInfo></body>`))
		default:
			c.send(id, stream, num, 200, classOffset, nil, nil)
		}
	}
}

func (cam *camera) play(c *conn, stream byte, num uint16, stop chan struct{}) {
	what := cam.main
	if stream == 1 {
		what = cam.sub
	}
	info := binary.LittleEndian.AppendUint32(nil, 0x32303031)
	info = binary.LittleEndian.AppendUint32(info, 32)
	info = binary.LittleEndian.AppendUint32(info, what.w)
	info = binary.LittleEndian.AppendUint32(info, what.h)
	info = append(append(info, 0, fps), make([]byte, 14)...)
	first := true
	out := func(data []byte) error { // in pieces, as a camera does
		for len(data) > 0 {
			n := min(len(data), 40000)
			var ext []byte
			if first {
				ext = c.lock(`<?xml version="1.0" encoding="UTF-8" ?><Extension version="1.1"><binaryData>1</binaryData><channelId>0</channelId></Extension>`)
				first = false
			}
			if err := c.send(3, stream, num, 200, classOffset, ext, data[:n]); err != nil {
				return err
			}
			data = data[n:]
		}
		return nil
	}
	if stream == 0 && cam.slow > 0 {
		time.Sleep(cam.slow)
	}
	out(info)
	tick := time.NewTicker(time.Second / fps)
	defer tick.Stop()
	start, heard := time.Now(), 0
	for i := 0; ; i++ {
		select {
		case <-stop:
			return
		case <-tick.C:
		}
		if cam.drop && time.Since(start) > 10*time.Second {
			log.Print("hangs up")
			c.Close()
			return
		}
		if out(video(what, what.frames[i%len(what.frames)], uint32(i*1_000_000/fps))) != nil {
			return
		}
		for ; heard < i*16000/1024/fps; heard++ {
			if out(sound(cam.sound[heard%len(cam.sound)])) != nil {
				return
			}
		}
	}
}

// replay sends what was recorded, much faster than it happened, and then an empty message. It is the small picture
// with a white bar of its own (made by the check), or the same as live.
func (cam *camera) replay(c *conn, num uint16, seconds int, stop chan struct{}) {
	what := cam.sub
	if cam.kept.frames != nil {
		what = cam.kept
	}
	info := binary.LittleEndian.AppendUint32(nil, 0x32303031)
	info = binary.LittleEndian.AppendUint32(info, 32)
	info = binary.LittleEndian.AppendUint32(info, what.w)
	info = binary.LittleEndian.AppendUint32(info, what.h)
	info = append(append(info, 0, fps), make([]byte, 14)...)
	out := func(data []byte) error {
		for len(data) > 0 {
			n := min(len(data), 30000)
			if err := c.send(143, 0, num, 200, classOffset, nil, data[:n]); err != nil { // bare, as some cameras do
				return err
			}
			data = data[n:]
		}
		return nil
	}
	out(info)
	for i := range seconds * fps {
		select {
		case <-stop:
			return
		default:
		}
		if out(video(what, what.frames[i%len(what.frames)], uint32(i*1_000_000/fps))) != nil {
			return
		}
	}
	log.Print("recording sent")
	c.send(143, 0, num, 200, classOffset, nil, nil)
}

func exists(path string) bool { _, err := os.Stat(path); return err == nil }

func outTime(name string, t time.Time) string {
	return fmt.Sprintf("<%s><year>%d</year><month>%d</month><day>%d</day><hour>%d</hour><minute>%d</minute><second>%d</second></%s>",
		name, t.Year(), int(t.Month()), t.Day(), t.Hour(), t.Minute(), t.Second(), name)
}

func inTime(text, name string) (time.Time, bool) {
	_, text, ok := strings.Cut(text, "<"+name+">")
	n := make([]int, 6)
	for i, part := range []string{"year", "month", "day", "hour", "minute", "second"} {
		if _, err := fmt.Sscan(inside(text, part), &n[i]); err != nil {
			ok = false
		}
	}
	return time.Date(n[0], time.Month(n[1]), n[2], n[3], n[4], n[5], 0, time.UTC), ok
}

func (c *conn) lock(xml string) []byte {
	out := []byte(xml)
	block, _ := aes.NewCipher(c.key[:])
	cipher.NewCFBEncrypter(block, []byte("0123456789abcdef")).XORKeyStream(out, out)
	return out
}

// shot is a picture that is different each time.
func shot(n int) []byte {
	img := image.NewRGBA(image.Rect(0, 0, 640, 360))
	draw.Draw(img, img.Bounds(), &image.Uniform{color.RGBA{uint8(40 + n*37%200), 90, 120, 255}}, image.Point{}, draw.Src)
	draw.Draw(img, image.Rect(n*40%600, 100, n*40%600+40, 260), image.White, image.Point{}, draw.Src)
	var out bytes.Buffer
	_ = jpeg.Encode(&out, img, nil)
	return out.Bytes()
}

func inside(text, tag string) string {
	_, rest, _ := strings.Cut(text, "<"+tag+">")
	value, _, _ := strings.Cut(rest, "<")
	return value
}

// unlock reads the command out of a move.
func unlock(c *conn, body []byte) string {
	if command := inside(open(c, body), "command"); command != "" {
		return command
	}
	return "?"
}

// open reads what was asked; an extension comes first, locked apart.
func open(c *conn, body []byte) string {
	block, _ := aes.NewCipher(c.key[:])
	for from := 0; from < len(body); from++ {
		out := make([]byte, len(body)-from)
		cipher.NewCFBDecrypter(block, []byte("0123456789abcdef")).XORKeyStream(out, body[from:])
		if bytes.HasPrefix(out, []byte("<?xml")) && bytes.Contains(out, []byte("<body>")) {
			return string(out)
		}
	}
	return ""
}

func main() {
	dir := flag.String("dir", "media", "where the files are")
	at := flag.String("at", ":9000", "where to listen")
	cam := &camera{}
	flag.BoolVar(&cam.full, "full", false, "both high-resolution places are taken")
	flag.BoolVar(&cam.drop, "drop", false, "hang up after ten seconds")
	flag.BoolVar(&cam.blind, "blind", false, "it gives no pictures, only video")
	flag.BoolVar(&cam.fixed, "fixed", false, "it can't be moved and has no alarm")
	flag.DurationVar(&cam.slow, "slow", 0, "how long the high-resolution picture takes to come")
	flag.DurationVar(&cam.person, "person", 0, "how long after someone listens it sees a person, every time again")
	flag.DurationVar(&cam.later, "later", 0, "how long after the start its card has one more person, told of nowhere else")
	flag.BoolVar(&cam.old, "old", false, "it refuses to be listened to, tells in the old way all the same, and answers no pings")
	flag.StringVar(&cam.card, "card", "events", "events, files (an older camera) or none")
	flag.IntVar(&cam.refuse, "refuse", 0, "the code it turns the right login away with")
	hevc := flag.Bool("hevc", false, "main.h265 in place of main.h264")
	flag.Parse()
	name := "main.h264"
	if *hevc {
		name = "main.h265"
	}
	cam.main = load(filepath.Join(*dir, name), 1920, 1080)
	cam.sub = load(filepath.Join(*dir, "sub.h264"), 640, 360)
	if kept := filepath.Join(*dir, "kept.h264"); exists(kept) {
		cam.kept = load(kept, 640, 360)
	}
	cam.sound = loadSound(filepath.Join(*dir, "sound.aac"))
	l, err := net.Listen("tcp", *at)
	if err != nil {
		log.Fatal(err)
	}
	log.Print("the stand-in camera is on")
	for {
		c, err := l.Accept()
		if err != nil {
			log.Fatal(err)
		}
		go cam.serve(c)
	}
}
