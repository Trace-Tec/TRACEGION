package main

import (
	"context"
	"encoding/json"
	"errors"
	"time"

	bc "monolith-reolink/baichuan"
)

const clock = "2006-01-02 15:04:05"

type seenEvent struct{ From, To, Kind string }

// events tells what the camera saw on a day and the day before it.
func (s *session) events(ctx context.Context, c *bc.Client, day string) {
	on, err := time.Parse("2006-01-02", day)
	if err != nil {
		s.finish("REFUSED")
		return
	}
	out, answered := []seenEvent{}, false
	for back := range 2 {
		ectx, cancel := context.WithTimeout(ctx, 15*time.Second)
		found, err := c.Events(ectx, 0, on.AddDate(0, 0, -back))
		cancel()
		answered = answered || err == nil
		for _, e := range found {
			out = append(out, seenEvent{e.From.Format(clock), e.To.Format(clock), e.Kind})
		}
	}
	if !answered {
		s.finish("REFUSED")
		return
	}
	text, _ := json.Marshal(out)
	s.push(pkt{kind: kindEvents, data: text})
	s.finish("DONE")
}

// clip plays a recording as it happened, then ends with DONE.
func (s *session) clip(ctx context.Context, c *bc.Client, q request) {
	from, err1 := time.Parse(clock, q.From)
	to, err2 := time.Parse(clock, q.To)
	if err1 != nil || err2 != nil {
		s.finish("REFUSED")
		return
	}
	shown := false
	for _, high := range []bool{q.High, !q.High} { // not every camera keeps both pictures
		rctx, cancel := context.WithTimeout(ctx, 10*time.Second)
		packets, stop, err := c.Clip(rctx, 0, from, to, high)
		cancel()
		if err != nil {
			var refused *bc.StatusError
			if errors.As(err, &refused) {
				continue
			}
			s.finish(code(err))
			return
		}
		shown = s.replay(ctx, packets)
		stop()
		if shown || ctx.Err() != nil {
			break
		}
	}
	if !shown {
		s.finish("REFUSED")
		return
	}
	s.finish("DONE")
}

func (s *session) replay(ctx context.Context, packets <-chan bc.MediaPacket) bool {
	var t track
	var began time.Time
	for {
		select {
		case <-ctx.Done():
			return t.started
		case p, ok := <-packets:
			if !ok {
				return t.started
			}
			// A gap in the recording, or two files that overlap, is no reason to wait.
			if t.started && (p.Kind == bc.MediaPacketIFrame || p.Kind == bc.MediaPacketPFrame) {
				if step := int32(p.TimestampMicrosecs - t.last); step < 0 || step > 1_000_000 {
					t.last = p.TimestampMicrosecs - 66_000
				}
			}
			if !t.take(s, p) {
				continue
			}
			if began.IsZero() {
				began = time.Now()
			}
			select {
			case <-time.After(time.Until(began.Add(time.Duration(t.us) * time.Microsecond))):
			case <-ctx.Done():
				return true
			}
		}
	}
}
