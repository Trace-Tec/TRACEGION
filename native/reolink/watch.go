package main

import (
	"bufio"
	"context"
	"encoding/binary"
	"errors"
	"io"
	"sync"
	"time"

	bc "monolith-reolink/baichuan"
)

// watch tells what the cameras see, without their pictures: one program for all of them. Each time someone or something
// comes into view it writes kindSeen, with the camera's place in the list where a frame has its time, and what it is;
// "ready" and "gone" say whether it listens to that camera.
func watch(in *bufio.Reader, out io.Writer, cameras []request, port int) {
	each(in, out, cameras, func(ctx context.Context, cfg bc.Config, tell func(kind int64, what []byte)) error {
		return watchOne(ctx, cfg, func(what string) { tell(kindSeen, []byte(what)) })
	}, port)
}

// each keeps one connection to every camera and runs do on it, again after a while when it ends, until the launcher closes
// the input. What is told comes with the camera's place in the list.
func each(in *bufio.Reader, out io.Writer, cameras []request, do func(context.Context, bc.Config, func(int64, []byte)) error, port int) {
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	go func() { _, _ = io.Copy(io.Discard, in); cancel() }() // until the launcher closes it, or is gone
	var mu sync.Mutex
	tell := func(kind int64, camera int, what []byte) {
		mu.Lock()
		defer mu.Unlock()
		facts := [8]int64{kind, int64(camera), 7: int64(len(what))}
		if binary.Write(out, binary.BigEndian, facts[:]) != nil {
			cancel()
			return
		}
		if _, err := out.Write(what); err != nil {
			cancel()
		}
	}
	var all sync.WaitGroup
	for i, q := range cameras {
		all.Add(1)
		go func() {
			defer all.Done()
			wait := first
			for ctx.Err() == nil {
				began := time.Now()
				err := do(ctx, bc.Config{Host: q.Host, Port: port, Username: q.User, Password: q.Password, Timeout: 8 * time.Second}, func(kind int64, what []byte) { tell(kind, i, what) })
				why := code(err)
				if why == "ACCOUNT" {
					return
				}
				if time.Since(began) > time.Minute {
					wait = first
				}
				if why == "LOGIN" { // asking often would lock the camera; it also says this when too many watch it
					wait = refused
				}
				select {
				case <-ctx.Done():
				case <-time.After(wait):
				}
				wait = min(wait*2, 2*time.Minute)
			}
		}()
	}
	all.Wait()
}

const first = 5 * time.Second

// refused: how long to wait after a camera turned the login down.
const refused = 10 * time.Minute

// stale: someone last told of this long ago is news when told again.
const stale = time.Minute

func watchOne(ctx context.Context, cfg bc.Config, saw func(string)) error {
	c, err := bc.Dial(ctx, cfg)
	if err != nil {
		return err
	}
	defer c.Close()
	in, cancel := context.WithTimeout(ctx, 10*time.Second)
	defer cancel()
	if err := c.Login(in); err != nil {
		return err
	}
	saw("ready")
	defer saw("gone")
	var before bc.Seen
	var at time.Time
	err = c.Watch(ctx, func(now bc.Seen) {
		if time.Since(at) > stale { // the word that it left never came
			before = bc.Seen{}
		}
		at = time.Now()
		switch { // only what has just come into view
		case now.Visitor && !before.Visitor:
			saw("visitor")
		case now.Person && !before.Person:
			saw("person")
		case now.Person: // already told; what else moves is not news
		case now.Vehicle && !before.Vehicle:
			saw("vehicle")
		case now.Animal && !before.Animal:
			saw("animal")
		case now.Motion && !before.Motion && !now.Vehicle && !now.Animal:
			saw("motion")
		}
		before = now
	})
	if err == nil {
		err = errors.New("ended")
	}
	return err
}
