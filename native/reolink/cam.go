// Reolink live view over the camera's own protocol (TCP 9000), for cameras without RTSP such as the E1. It writes no logs.
//
// A program of its own, not a library: two Go libraries in one Android process crash, and the VPN already is one.
// It reads one line of JSON, the camera and its login (never on the command line, where others could see it), then
// what the camera should do (one to a line: up, down, left, right, stop; "alarm" and "quiet"; "say", the samples a second
// and the sound as base64), plays until its input closes, and writes each frame as eight 64-bit numbers and the bytes themselves.
package main

import (
	"bufio"
	"context"
	"encoding/base64"
	"encoding/binary"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"os"
	"os/signal"
	"strconv"
	"strings"
	"sync"
	"syscall"
	"time"

	"monolith-reolink/sps"

	bc "monolith-reolink/baichuan"
)

const (
	kindKey, kindFrame, kindAudio, kindIdle, kindEnd = 1, 2, 3, 4, 5
	kindFixed                                        = 6  // the camera can't be moved
	kindSeen                                         = 7  // someone or something came into view (watch.go)
	kindDone                                         = 8  // a "say", "alarm" or "quiet" is over: its name, and " no" when the camera refused
	kindPicture                                      = 9  // a JPEG of one of the cameras (pictures.go)
	kindEvents                                       = 10 // what the camera saw, as JSON, the last first (clips.go)
	maxQueued                                        = 20 // video frames waiting before we skip ahead
)

type pkt struct {
	kind, codec int
	w, h        int
	us          int64
	data        []byte
}

type session struct {
	mu      sync.Mutex
	wake    chan struct{}
	q       []pkt
	video   int
	ways    chan string // where to move the camera
	tasks   chan string // the alarm, or something to say
	skipped int
	low     bool // actually playing low resolution
	err     string
	ended   bool
	needKey bool
}

func (s *session) signal() {
	select {
	case s.wake <- struct{}{}:
	default:
	}
}

func (s *session) finish(code string) {
	s.mu.Lock()
	if !s.ended {
		s.ended, s.err = true, code
	}
	s.mu.Unlock()
	s.signal()
}

func (s *session) push(p pkt) {
	s.mu.Lock()
	switch p.kind {
	case kindKey:
		// A new key frame lets us drop everything older if the player has fallen behind.
		if s.video > maxQueued || s.needKey {
			s.skipped += s.video
			s.q, s.video, s.needKey = nil, 0, false
		}
		s.video++
	case kindFrame:
		if s.needKey {
			s.skipped++
			s.mu.Unlock()
			return
		}
		if s.video > 3*maxQueued {
			s.needKey = true
			s.skipped++
			s.mu.Unlock()
			return
		}
		s.video++
	}
	s.q = append(s.q, p)
	s.mu.Unlock()
	s.signal()
}

func code(err error) string {
	if errors.Is(err, bc.ErrAccountOnly) {
		return "ACCOUNT"
	}
	var se *bc.StatusError
	if errors.As(err, &se) {
		switch {
		case se.MsgID == 1 && se.Code == 401:
			return "LOGIN"
		case se.MsgID == 1: // not the password: a login that is locked, for one
			return fmt.Sprintf("LOCKED %d", se.Code)
		case se.Code == 430:
			return "FULL"
		}
		return "REFUSED"
	}
	return "UNREACHABLE"
}

func (s *session) run(ctx context.Context, cfg bc.Config, q request) {
	c, err := bc.Dial(ctx, cfg)
	if err != nil {
		s.finish("UNREACHABLE")
		return
	}
	defer c.Close()
	sctx, cancel := context.WithTimeout(ctx, 10*time.Second)
	defer cancel()
	if err := c.Login(sctx); err != nil {
		s.finish(code(err))
		return
	}
	if q.Ask { // only whether the login is right, and the camera's name
		nctx, cancel := context.WithTimeout(ctx, 3*time.Second)
		defer cancel()
		name, _ := c.Name(nctx)
		s.finish("NAME " + name)
		return
	}
	if q.Events != "" {
		s.events(ctx, c, q.Events)
		return
	}
	if q.From != "" {
		s.clip(ctx, c, q)
		return
	}
	high := q.High
	go s.steer(ctx, c)
	go s.act(ctx, c)
	st := bc.StreamSub
	if high {
		st = bc.StreamMain
	}
	// The high picture's first frame is big and slow to come, so the low one shows until it is here.
	var early *bc.MediaReader
	if high {
		ectx, cancel := context.WithTimeout(ctx, 2*time.Second)
		early, _ = c.StartPreview(ectx, 0, bc.StreamSub)
		cancel()
	}
	r, err := c.StartPreview(sctx, 0, st)
	if err != nil && high && early != nil && code(err) == "FULL" {
		// Both high-resolution places are taken, so stay with low resolution.
		high, r, early, err = false, early, nil, nil
	} else if err != nil && high && code(err) == "FULL" {
		high = false
		r, err = c.StartPreview(sctx, 0, bc.StreamSub)
	}
	if err != nil {
		s.finish(code(err))
		return
	}
	defer r.Close()
	s.mu.Lock()
	s.low = !high
	s.mu.Unlock()
	const quiet = 6 * time.Second
	idle := time.NewTimer(quiet)
	defer idle.Stop()
	var main, small track
	var earlyPackets <-chan bc.MediaPacket
	if early != nil {
		earlyPackets = early.Packets
	}
	dropEarly := func() {
		if early != nil {
			go early.Close() // it waits for the camera's answer
			early, earlyPackets = nil, nil
		}
	}
	defer dropEarly()
	for {
		select {
		case <-ctx.Done():
			s.finish("CLOSED")
			return
		case <-idle.C:
			s.finish("LOST")
			return
		case p, ok := <-earlyPackets:
			if !ok {
				early, earlyPackets = nil, nil
				continue
			}
			if p.Kind != bc.MediaPacketAAC && small.take(s, p) {
				idle.Reset(quiet)
			}
		case p, ok := <-r.Packets:
			if !ok {
				s.finish("LOST")
				return
			}
			if main.take(s, p) {
				idle.Reset(quiet)
				dropEarly()
			}
		}
	}
}

// track is one stream of the camera on its way to the player: its size and its clock.
type track struct {
	w, h    int
	last    uint32
	us      int64
	started bool
}

// take passes a packet on; whether it was a picture. Nothing goes on before the first key frame.
func (t *track) take(s *session, p bc.MediaPacket) bool {
	switch p.Kind {
	case bc.MediaPacketInfoV1, bc.MediaPacketInfoV2:
		t.w, t.h = int(p.Width), int(p.Height)
	case bc.MediaPacketIFrame, bc.MediaPacketPFrame:
		if t.started {
			t.us += int64(int32(p.TimestampMicrosecs - t.last))
		} else if p.Kind != bc.MediaPacketIFrame {
			return false
		}
		t.started = true
		t.last = p.TimestampMicrosecs
		k := pkt{kind: kindFrame, codec: 264, us: t.us, w: t.w, h: t.h, data: p.Data}
		if p.Kind == bc.MediaPacketIFrame {
			k.kind = kindKey
		}
		if p.Codec == "H265" {
			k.codec = 265
		}
		if p.Kind == bc.MediaPacketIFrame && k.codec == 264 {
			k.data = sps.Fix(k.data)
		}
		s.push(k)
		return true
	case bc.MediaPacketAAC:
		if t.started {
			s.push(pkt{kind: kindAudio, us: t.us, data: p.Data})
		}
	}
	return false
}

// steer passes the remote's moves on to the camera. A camera that can't move says so once per try.
func (s *session) steer(ctx context.Context, c *bc.Client) {
	for {
		select {
		case <-ctx.Done():
			return
		case way := <-s.ways:
			mctx, cancel := context.WithTimeout(ctx, 3*time.Second)
			err := c.Move(mctx, 0, way, 32)
			cancel()
			var refused *bc.StatusError
			if way != "stop" && errors.As(err, &refused) {
				s.push(pkt{kind: kindFixed})
			}
		}
	}
}

// act sounds the alarm and talks through the camera, one after the other.
func (s *session) act(ctx context.Context, c *bc.Client) {
	for {
		select {
		case <-ctx.Done():
			return
		case task := <-s.tasks:
			name, rest, _ := strings.Cut(task, " ")
			tctx, cancel := context.WithTimeout(ctx, 60*time.Second)
			var err error
			switch name {
			case "alarm":
				err = c.Alarm(tctx, 0, 2)
			case "quiet":
				err = c.Alarm(tctx, 0, 0)
			case "say":
				rate, sound, _ := strings.Cut(rest, " ")
				var hz int
				var raw []byte
				if hz, err = strconv.Atoi(rate); err == nil {
					raw, err = base64.StdEncoding.DecodeString(sound)
				}
				if err == nil {
					pcm := make([]int16, len(raw)/2)
					for i := range pcm {
						pcm[i] = int16(binary.LittleEndian.Uint16(raw[2*i:]))
					}
					err = c.Say(tctx, 0, pcm, hz)
				}
			}
			cancel()
			if err != nil {
				name += " no"
			}
			s.push(pkt{kind: kindDone, data: []byte(name)})
		}
	}
}

type request struct {
	Host, User, Password string
	High                 bool
	Ask                  bool      // don't play: end with "NAME " and the camera's name
	Events               string    // don't play: tell what the camera saw on this day (2027-01-31) and the one before
	From, To             string    // play what it recorded between these (2027-01-31 23:25:00), on its own clock
	Watch                []request // don't play: tell what these cameras see
	Pictures             []request // don't play: a picture of each of these cameras, over and over
}

// next waits up to a tenth of a second. facts: kind, microseconds, width, height, codec, skipped frames, low resolution.
func (s *session) next() (facts [7]int64, data []byte) {
	t := time.NewTimer(100 * time.Millisecond)
	defer t.Stop()
	for {
		s.mu.Lock()
		facts = [7]int64{kindIdle, 0, 0, 0, 0, int64(s.skipped), 0}
		if s.low {
			facts[6] = 1
		}
		if len(s.q) > 0 {
			p := s.q[0]
			s.q[0] = pkt{}
			s.q = s.q[1:]
			if p.kind == kindKey || p.kind == kindFrame {
				s.video--
			}
			s.mu.Unlock()
			facts[0], facts[1], facts[2], facts[3], facts[4] = int64(p.kind), p.us, int64(p.w), int64(p.h), int64(p.codec)
			return facts, p.data
		}
		ended, err := s.ended, s.err
		s.mu.Unlock()
		if ended {
			facts[0] = kindEnd
			return facts, []byte(err)
		}
		select {
		case <-s.wake:
		case <-t.C:
			return facts, nil
		}
	}
}

func serve(in io.Reader, out io.Writer, port int) {
	lines := bufio.NewReader(in)
	line, err := lines.ReadBytes('\n')
	var q request
	if err != nil || json.Unmarshal(line, &q) != nil {
		return
	}
	if len(q.Watch) > 0 {
		watch(lines, out, q.Watch, port)
		return
	}
	if len(q.Pictures) > 0 {
		pictures(lines, out, q.Pictures, port)
		return
	}
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	s := &session{wake: make(chan struct{}, 1), ways: make(chan string, 8), tasks: make(chan string, 4)}
	go func() { // until the launcher closes the camera, or is gone: what comes in are moves, one to a line
		defer cancel()
		moving := false
		for {
			line, err := lines.ReadString('\n')
			if err != nil {
				if moving { // it must not go on turning by itself
					s.ways <- "stop"
					time.Sleep(300 * time.Millisecond)
				}
				return
			}
			switch way := strings.TrimSpace(line); way {
			case "up", "down", "left", "right", "stop":
				moving = way != "stop"
				select {
				case s.ways <- way:
				default: // the camera is slow to answer; it still gets the last "stop"
					if way == "stop" {
						go func() { s.ways <- way }()
					}
				}
			default:
				if name, _, _ := strings.Cut(way, " "); name == "say" || name == "alarm" || name == "quiet" {
					select {
					case s.tasks <- way:
					default: // it is still busy with the last ones
						s.push(pkt{kind: kindDone, data: []byte(name + " no")})
					}
				}
			}
		}
	}()
	done := make(chan struct{})
	go func() {
		defer close(done)
		s.run(ctx, bc.Config{Host: q.Host, Port: port, Username: q.User, Password: q.Password, Timeout: 8 * time.Second}, q)
	}()
	for {
		facts, data := s.next()
		if binary.Write(out, binary.BigEndian, append(facts[:], int64(len(data)))) != nil {
			break
		}
		if _, err := out.Write(data); err != nil || facts[0] == kindEnd {
			break
		}
	}
	cancel()
	select { // time to tell the camera, so its place is free at once
	case <-done:
	case <-time.After(time.Second):
	}
}

func main() {
	signal.Ignore(syscall.SIGPIPE)
	serve(os.Stdin, os.Stdout, 9000)
}
