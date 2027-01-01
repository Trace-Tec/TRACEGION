package main

import (
	"bufio"
	"context"
	"io"
	"time"

	bc "monolith-reolink/baichuan"
)

// pictures keeps sending a small picture of every camera: what a TV too small for six videos at once shows of them. One
// program for all of them. An empty picture: this camera doesn't give any.
func pictures(in *bufio.Reader, out io.Writer, cameras []request, port int) {
	each(in, out, cameras, func(ctx context.Context, cfg bc.Config, tell func(int64, []byte)) error {
		c, err := bc.Dial(ctx, cfg)
		if err != nil {
			return err
		}
		defer c.Close()
		for failed := 0; ; {
			began := time.Now()
			sctx, cancel := context.WithTimeout(ctx, 6*time.Second)
			jpeg, err := c.Snap(sctx, 0)
			cancel()
			if err == nil {
				failed = 0
				tell(kindPicture, jpeg)
			} else if failed++; failed == 2 || c.Err() != nil || code(err) != "UNREACHABLE" {
				tell(kindPicture, nil)
				return err
			}
			select {
			case <-ctx.Done():
				return ctx.Err()
			case <-time.After(pictureEvery - time.Since(began)):
			}
		}
	}, port)
}

const pictureEvery = time.Second
