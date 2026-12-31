package sps

import (
	"bytes"
	"encoding/hex"
	"math/rand"
	"testing"
)

// 2560x1440 High profile from Apple's encoder: like the E1's, it doesn't say how many frames are reordered.
func TestSaysNoFramesAreReordered(t *testing.T) {
	nal, _ := hex.DecodeString("27640032ac56802800b590")
	fixed, before, err := Rewrite(nal)
	if err != nil || before.Stated {
		t.Fatal(before, err)
	}
	again, after, err := Rewrite(fixed)
	if err != nil || !after.Stated || after.Reorder != 0 || after.Refs != before.Refs || !bytes.Equal(fixed, again) {
		t.Fatal(after, err)
	}
	picture := []byte{0, 0, 0, 1, 0x65, 1, 2, 3}
	frame := append(append([]byte{0, 0, 0, 1}, nal...), picture...)
	if got := Fix(frame); !bytes.Equal(got, append(append([]byte{0, 0, 0, 1}, fixed...), picture...)) {
		t.Fatal("the rest of the frame changed")
	}
}

func TestLeavesWhatItCannotRead(t *testing.T) {
	random := rand.New(rand.NewSource(1))
	for i := 0; i < 50000; i++ {
		b := make([]byte, random.Intn(60))
		random.Read(b)
		if len(b) > 8 {
			copy(b, []byte{0, 0, 0, 1, 0x67, 100})
		}
		Fix(b)
	}
}
