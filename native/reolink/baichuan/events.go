package baichuan

import (
	"context"
	"errors"
	"regexp"
	"strings"
	"time"
)

const (
	// Some cameras forget that they were asked: again this often until they tell something, and now and then after that.
	askAgain, askAfter = 30 * time.Second, 5 * time.Minute
	// How long only listening may be quiet. Not every camera answers the pings.
	patience = 90 * time.Second
	// A camera that tells nothing by itself: how often its memory card is asked what it saw.
	lookEvery = 30 * time.Second
)

// Seen is what a camera sees at the moment.
type Seen struct{ Person, Visitor, Vehicle, Animal, Motion bool }

// Watch asks the camera to tell what it sees, and calls saw each time it does, until the connection or ctx ends.
// The camera does the looking itself. Added for this launcher; not part of reolinkproxy.
func (c *Client) Watch(ctx context.Context, saw func(Seen)) error {
	if err := c.Login(ctx); err != nil {
		return err
	}
	c.patience.Store(int64(patience))
	told, stop := c.Subscribe(msgIDMotion)
	defer stop()
	// Which of these a camera listens to differs, and one that refuses or doesn't answer may still tell.
	ask := func() error {
		for _, channel := range []uint8{0, 251, 250} {
			if err := c.sendNoReply(request{MsgID: msgIDMotionRequest, ChannelID: channel, Class: classModernWithOffset}); err != nil {
				return err
			}
		}
		return nil
	}
	if err := ask(); err != nil {
		return err
	}
	asked := time.Now()
	again := time.NewTicker(askAgain)
	defer again.Stop()
	heard := make(chan struct{})
	card := make(chan Seen, 1)
	go c.look(ctx, heard, card)
	for silent := true; ; {
		select {
		case msg := <-told:
			if s, ok := parseSeen(msg.XML); ok {
				if silent {
					silent = false
					close(heard)
				}
				saw(s)
			}
		case s := <-card:
			saw(s)
			saw(Seen{})
		case <-again.C:
			if silent || time.Since(asked) >= askAfter {
				if err := ask(); err != nil {
					return err
				}
				asked = time.Now()
			}
		case <-c.closed:
			return c.closeErr.get()
		case <-ctx.Done():
			return ctx.Err()
		}
	}
}

// look asks the memory card what is new, until the camera tells by itself or has no card.
func (c *Client) look(ctx context.Context, heard <-chan struct{}, card chan<- Seen) {
	tick := time.NewTicker(lookEvery)
	defer tick.Stop()
	var last time.Time
	for known := false; ; {
		select {
		case <-tick.C:
		case <-heard:
			return
		case <-c.closed:
			return
		case <-ctx.Done():
			return
		}
		found, err := c.newest(ctx, last)
		if err != nil {
			var refused *StatusError
			if errors.As(err, &refused) || errors.Is(err, errNoHandle) {
				return
			}
			continue
		}
		var now Seen
		for _, event := range found {
			if event.From.After(last) {
				last = event.From
			}
			now = now.and(kinds(event.Kind))
		}
		news := known && now != (Seen{}) // what it saw before is none
		if known = true; !news {
			continue
		}
		select {
		case card <- now:
		default:
		}
	}
}

// newest is what the card has after last. The camera's own day is today's, yesterday's or tomorrow's here.
func (c *Client) newest(ctx context.Context, last time.Time) (out []Event, err error) {
	ctx, cancel := context.WithTimeout(ctx, 20*time.Second)
	defer cancel()
	today := time.Now().UTC().Truncate(24 * time.Hour)
	answered := false
	for back := 1; back >= -1; back-- {
		from := today.AddDate(0, 0, -back)
		if !last.IsZero() {
			if from.Add(24*time.Hour).Before(last) || from.Add(24*time.Hour).Equal(last) {
				continue
			}
			if from.Before(last) {
				from = last.Add(time.Second)
			}
		}
		found, problem := c.eventsFrom(ctx, 0, from)
		if problem != nil {
			err = problem
			continue
		}
		answered = true
		for _, event := range found {
			if event.From.After(last) { // one that was going on then isn't new
				out = append(out, event)
			}
		}
	}
	if answered {
		err = nil
	}
	return out, err
}

func (s Seen) and(t Seen) Seen {
	return Seen{s.Person || t.Person, s.Visitor || t.Visitor, s.Vehicle || t.Vehicle, s.Animal || t.Animal, s.Motion || t.Motion}
}

// kinds reads the camera's words for what it saw.
func kinds(words string) (s Seen) {
	for _, kind := range strings.Split(strings.ToLower(words), ",") {
		switch strings.TrimSpace(kind) {
		case "", "none", "dn", "daynight", "sched", "manual", "loss":
		case "people", "person", "human", "face":
			s.Person = true
		case "visitor":
			s.Visitor = true
		case "vehicle", "car":
			s.Vehicle = true
		case "dog_cat", "dog", "cat", "pet":
			s.Animal = true
		default: // MD, PIR, other, and what newer cameras think of
			s.Motion = true
		}
	}
	return s
}

// Not every camera wraps and writes these the same way.
var (
	alarmEvent = regexp.MustCompile(`(?is)<AlarmEvent\b[^>]*>(.*?)</AlarmEvent>`)
	alarmWords = regexp.MustCompile(`(?is)<(?:status|AItype)\b[^>]*>([^<]*)<`)
)

func parseSeen(text string) (s Seen, ok bool) {
	for _, event := range alarmEvent.FindAllStringSubmatch(text, -1) {
		ok = true
		for _, words := range alarmWords.FindAllStringSubmatch(event[1], -1) {
			s = s.and(kinds(words[1]))
		}
	}
	return s, ok
}
