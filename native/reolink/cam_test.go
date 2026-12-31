package main

import (
	"bytes"
	"encoding/binary"
	"io"
	"net"
	"strings"
	"testing"
	"time"
)

func ask(t *testing.T, port int, line string) ([8]int64, string) {
	in, write := io.Pipe()
	read, out := io.Pipe()
	done := make(chan struct{})
	go func() { serve(in, out, port); out.Close(); close(done) }()
	go write.Write([]byte(line))
	defer func() {
		write.Close()
		select {
		case <-done:
		case <-time.After(3 * time.Second):
			t.Error("didn't stop")
		}
	}()
	for {
		var facts [8]int64
		if err := binary.Read(read, binary.BigEndian, &facts); err != nil {
			return facts, ""
		}
		data := make([]byte, facts[7])
		io.ReadFull(read, data)
		if facts[0] != kindIdle {
			return facts, string(data)
		}
	}
}

func TestSaysWhenThereIsNoCamera(t *testing.T) {
	l, _ := net.Listen("tcp", "127.0.0.1:0")
	port := l.Addr().(*net.TCPAddr).Port
	l.Close()
	if facts, why := ask(t, port, `{"Host":"127.0.0.1","User":"a","Password":"b"}`+"\n"); facts[0] != kindEnd || why != "UNREACHABLE" {
		t.Fatal(facts, why)
	}
}

func TestIgnoresWhatIsNotARequest(t *testing.T) {
	var out bytes.Buffer
	serve(strings.NewReader("nonsense\n"), &out, 9000)
	serve(strings.NewReader(""), &out, 9000)
	if out.Len() != 0 {
		t.Fatal(out.Len())
	}
}

func TestSkipsToAKeyFrameWhenThePlayerIsBehind(t *testing.T) {
	s := &session{wake: make(chan struct{}, 1)}
	s.push(pkt{kind: kindKey})
	for i := 0; i < 100; i++ {
		s.push(pkt{kind: kindFrame})
	}
	s.push(pkt{kind: kindKey, us: 7})
	if facts, _ := s.next(); facts[0] != kindKey || facts[1] != 7 || facts[5] == 0 {
		t.Fatal(facts)
	}
}
