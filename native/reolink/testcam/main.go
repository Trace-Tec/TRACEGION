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
	main, sub         clip
	sound             [][]byte
	slow              time.Duration
	refuse            int
	person            time.Duration
	full, drop, fixed bool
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
			c.send(31, stream, num, 200, classOffset, nil, nil)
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
						c.send(33, 0, 0, 200, classOffset, nil, c.lock(`<?xml version="1.0" encoding="UTF-8" ?><body><AlarmEventList version="1.1"><AlarmEvent version="1.1"><channelId>0</channelId><status>`+status+`</status><AItype>`+kind+`</AItype></AlarmEvent></AlarmEventList></body>`))
					}
				}()
			}
		case id == 18:
			log.Printf("moves %s", unlock(c, body))
			c.send(18, stream, num, map[bool]uint16{false: 200, true: 400}[cam.fixed], classOffset, nil, nil)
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

func (c *conn) lock(xml string) []byte {
	out := []byte(xml)
	block, _ := aes.NewCipher(c.key[:])
	cipher.NewCFBEncrypter(block, []byte("0123456789abcdef")).XORKeyStream(out, out)
	return out
}

// unlock reads the command out of a move.
func unlock(c *conn, body []byte) string {
	block, _ := aes.NewCipher(c.key[:])
	for from := 0; from < len(body); from++ { // the extension comes first, locked apart
		out := make([]byte, len(body)-from)
		cipher.NewCFBDecrypter(block, []byte("0123456789abcdef")).XORKeyStream(out, body[from:])
		if i := bytes.Index(out, []byte("<command>")); i >= 0 && bytes.HasPrefix(out, []byte("<?xml")) {
			return string(out[i+9 : i+9+bytes.IndexByte(out[i+9:], '<')])
		}
	}
	return "?"
}

func main() {
	dir := flag.String("dir", "media", "where the files are")
	at := flag.String("at", ":9000", "where to listen")
	cam := &camera{}
	flag.BoolVar(&cam.full, "full", false, "both high-resolution places are taken")
	flag.BoolVar(&cam.drop, "drop", false, "hang up after ten seconds")
	flag.BoolVar(&cam.fixed, "fixed", false, "it can't be moved")
	flag.DurationVar(&cam.slow, "slow", 0, "how long the high-resolution picture takes to come")
	flag.DurationVar(&cam.person, "person", 0, "how long after someone listens it sees a person, every time again")
	flag.IntVar(&cam.refuse, "refuse", 0, "the code it turns the right login away with")
	hevc := flag.Bool("hevc", false, "main.h265 in place of main.h264")
	flag.Parse()
	name := "main.h264"
	if *hevc {
		name = "main.h265"
	}
	cam.main = load(filepath.Join(*dir, name), 1920, 1080)
	cam.sub = load(filepath.Join(*dir, "sub.h264"), 640, 360)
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
