// Reolink live view over the camera's own protocol (TCP 9000), for cameras without RTSP such as the E1. It writes no logs.
//
// A program of its own, not a library: two Go libraries in one Android process crash, and the VPN already is one.
// It reads one line of JSON, the camera and its login (never on the command line, where others could see it), plays
// until its input closes, and writes each frame as eight 64-bit numbers and the bytes themselves.
package main

import (
	"bufio"
	"context"
	"encoding/binary"
	"encoding/json"
	"errors"
	"io"
	"os"
	"os/signal"
	"sync"
	"syscall"
	"time"

	"monolith-reolink/sps"

	bc "monolith-reolink/baichuan"
)

const (
	kindKey, kindFrame, kindAudio, kindIdle, kindEnd = 1, 2, 3, 4, 5
	maxQueued                                        = 20 // video frames waiting before we skip ahead
)

type pkt struct {
	kind, codec int
	us          int64
	data        []byte
}

type session struct {
	mu      sync.Mutex
	wake    chan struct{}
	q       []pkt
	video   int
	w, h    int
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
	var se *bc.StatusError
	if errors.As(err, &se) {
		switch {
		case se.MsgID == 1 && (se.Code == 401 || se.Code == 403 || se.Code == 406):
			return "LOGIN"
		case se.Code == 430:
			return "FULL"
		}
		return "REFUSED"
	}
	return "UNREACHABLE"
}

func (s *session) run(ctx context.Context, cfg bc.Config, high, ask bool) {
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
	if ask { // only whether the login is right, and the camera's name
		nctx, cancel := context.WithTimeout(ctx, 3*time.Second)
		defer cancel()
		name, _ := c.Name(nctx)
		s.finish("NAME " + name)
		return
	}
	st := bc.StreamSub
	if high {
		st = bc.StreamMain
	}
	r, err := c.StartPreview(sctx, 0, st)
	if err != nil && high && code(err) == "FULL" {
		// Both high-resolution places are taken, so use low resolution.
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
	var last uint32
	var us int64
	first := true
	for {
		select {
		case <-ctx.Done():
			s.finish("CLOSED")
			return
		case <-idle.C:
			s.finish("LOST")
			return
		case p, ok := <-r.Packets:
			if !ok {
				s.finish("LOST")
				return
			}
			switch p.Kind {
			case bc.MediaPacketInfoV1, bc.MediaPacketInfoV2:
				s.mu.Lock()
				s.w, s.h = int(p.Width), int(p.Height)
				s.mu.Unlock()
			case bc.MediaPacketIFrame, bc.MediaPacketPFrame:
				idle.Reset(quiet)
				if first {
					if p.Kind != bc.MediaPacketIFrame {
						continue
					}
					first = false
				} else {
					us += int64(int32(p.TimestampMicrosecs - last))
				}
				last = p.TimestampMicrosecs
				k := pkt{kind: kindFrame, codec: 264, us: us, data: p.Data}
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
			case bc.MediaPacketAAC:
				if !first {
					s.push(pkt{kind: kindAudio, us: us, data: p.Data})
				}
			}
		}
	}
}

type request struct {
	Host, User, Password string
	High                 bool
	Ask                  bool // don't play: end with "NAME " and the camera's name
}

// next waits up to a tenth of a second. facts: kind, microseconds, width, height, codec, skipped frames, low resolution.
func (s *session) next() (facts [7]int64, data []byte) {
	t := time.NewTimer(100 * time.Millisecond)
	defer t.Stop()
	for {
		s.mu.Lock()
		facts = [7]int64{kindIdle, 0, int64(s.w), int64(s.h), 0, int64(s.skipped), 0}
		if s.low {
			facts[6] = 1
		}
		if len(s.q) > 0 {
			p := s.q[0]
			s.q[0] = pkt{}
			s.q = s.q[1:]
			if p.kind != kindAudio {
				s.video--
			}
			s.mu.Unlock()
			facts[0], facts[1], facts[4] = int64(p.kind), p.us, int64(p.codec)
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
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	go func() { // the launcher closed the camera, or is gone
		io.Copy(io.Discard, lines)
		cancel()
	}()
	s := &session{wake: make(chan struct{}, 1)}
	done := make(chan struct{})
	go func() {
		defer close(done)
		s.run(ctx, bc.Config{Host: q.Host, Port: port, Username: q.User, Password: q.Password, Timeout: 8 * time.Second}, q.High, q.Ask)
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
