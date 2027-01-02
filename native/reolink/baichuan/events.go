package baichuan

import (
	"context"
	"encoding/xml"
	"strings"
	"time"
)

// Some cameras forget the first time they are asked: they are asked again this often until they tell something.
const askAgain = 30 * time.Second

// Seen is what a camera sees at the moment.
type Seen struct{ Person, Visitor, Vehicle, Animal, Motion bool }

// Watch asks the camera to tell what it sees, and calls saw each time it does, until the connection or ctx ends.
// The camera does the looking itself. Added for this launcher; not part of reolinkproxy.
func (c *Client) Watch(ctx context.Context, saw func(Seen)) error {
	if err := c.Login(ctx); err != nil {
		return err
	}
	told, stop := c.Subscribe(msgIDMotion)
	defer stop()
	// Not every camera answers this, and one that doesn't may still tell.
	ask := func() error {
		return c.sendNoReply(request{MsgID: msgIDMotionRequest, ChannelID: 251, Class: classModernWithOffset})
	}
	if err := ask(); err != nil {
		return err
	}
	again := time.NewTicker(askAgain)
	defer again.Stop()
	heard := false
	for {
		select {
		case msg := <-told:
			if s, ok := parseSeen(msg.XML); ok {
				heard = true
				saw(s)
			}
		case <-again.C:
			if !heard {
				if err := ask(); err != nil {
					return err
				}
			}
		case <-c.closed:
			return c.closeErr.get()
		case <-ctx.Done():
			return ctx.Err()
		}
	}
}

func parseSeen(text string) (s Seen, ok bool) {
	var body struct {
		Lists []struct {
			Events []struct {
				Status string  `xml:"status"`
				Types  *string `xml:"AItype"`
			} `xml:"AlarmEvent"`
		} `xml:"AlarmEventList"`
	}
	if xml.Unmarshal([]byte(strings.TrimRight(text, "\x00")), &body) != nil {
		return s, false
	}
	for _, list := range body.Lists {
		for _, event := range list.Events {
			ok = true
			s.Visitor = s.Visitor || strings.Contains(event.Status, "visitor")
			s.Motion = s.Motion || strings.Contains(event.Status, "MD")
			if event.Types == nil {
				continue
			}
			for _, kind := range strings.Split(*event.Types, ",") {
				switch strings.TrimSpace(kind) {
				case "", "none":
				case "people", "face":
					s.Person = true
				case "vehicle":
					s.Vehicle = true
				case "dog_cat":
					s.Animal = true
				default:
					s.Motion = true
				}
			}
		}
	}
	return s, ok
}
