package baichuan

import (
	"context"
	"encoding/binary"
	"encoding/xml"
	"errors"
	"fmt"
	"strconv"
	"strings"
	"time"
)

// tag is the text of the first <name> in text; "" without one.
func tag(text, name string) string {
	_, rest, ok := strings.Cut(text, "<"+name+">")
	if !ok {
		return ""
	}
	value, _, ok := strings.Cut(rest, "</"+name+">")
	if !ok {
		return ""
	}
	return strings.TrimSpace(value)
}

// Alarm sounds the camera's siren for about five seconds each of times, or ends it with 0.
func (c *Client) Alarm(ctx context.Context, channel uint8, times int) error {
	if err := c.Login(ctx); err != nil {
		return err
	}
	play := func(mode, times, on int) error {
		_, err := c.sendRequest(ctx, request{
			MsgID:     msgIDPlayAudio,
			ChannelID: channel,
			Class:     classModernWithOffset,
			Extension: channelExtension(channel, ""),
			Body:      []byte(fmt.Sprintf(`%s<body><audioPlayInfo version="1.1"><channelId>%d</channelId><playMode>%d</playMode><playDuration>10</playDuration><playTimes>%d</playTimes><onOff>%d</onOff></audioPlayInfo></body>`, xml.Header, channel, mode, times, on)),
		})
		return err
	}
	if times > 0 {
		return play(0, times, 1)
	}
	// A siren that was given a number of times only ends once it was started by hand.
	_ = play(2, 1, 1)
	return play(2, 1, 0)
}

const talkMagic = 0x62773130

// Say plays pcm (one channel, 16 bits, rate samples a second) through the camera's speaker, and waits until it is out.
func (c *Client) Say(ctx context.Context, channel uint8, pcm []int16, rate int) error {
	if err := c.Login(ctx); err != nil {
		return err
	}
	able, err := c.sendRequest(ctx, request{MsgID: msgIDTalkAbility, ChannelID: channel, Class: classModernWithOffset, Extension: channelExtension(channel, "")})
	if err != nil {
		return err
	}
	// The first sound setup that is ADPCM; what the camera says of it goes back to it as it is.
	setup := ""
	for _, part := range strings.Split(able.XML, "<audioConfig>")[1:] {
		part, _, _ = strings.Cut(part, "</audioConfig>")
		if strings.EqualFold(tag(part, "audioType"), "adpcm") {
			setup = part
			break
		}
	}
	to, _ := strconv.Atoi(tag(setup, "sampleRate"))
	length, _ := strconv.Atoi(tag(setup, "lengthPerEncoder"))
	if to < 4000 || to > 48000 || length < 64 || length > 8192 || length%2 != 0 {
		return errors.New("the camera can't be talked through")
	}
	duplex, mode := tag(able.XML, "duplex"), tag(able.XML, "audioStreamMode")
	if duplex == "" {
		duplex = "FDX"
	}
	if mode == "" {
		mode = "followVideoStream"
	}
	precision := tag(setup, "samplePrecision")
	if precision == "" {
		precision = "16"
	}
	track := tag(setup, "soundTrack")
	if track == "" {
		track = "mono"
	}
	reset := func(ctx context.Context) {
		_, _ = c.sendRequest(ctx, request{MsgID: msgIDTalkReset, ChannelID: channel, Class: classModernWithOffset, Extension: channelExtension(channel, "")})
	}
	begin := func() error {
		_, err := c.sendRequest(ctx, request{
			MsgID:     msgIDTalkConfig,
			ChannelID: channel,
			Class:     classModernWithOffset,
			Extension: channelExtension(channel, ""),
			Body: []byte(fmt.Sprintf(`%s<body><TalkConfig version="1.1"><channelId>%d</channelId><duplex>%s</duplex><audioStreamMode>%s</audioStreamMode><audioConfig><audioType>adpcm</audioType><sampleRate>%d</sampleRate><samplePrecision>%s</samplePrecision><lengthPerEncoder>%d</lengthPerEncoder><soundTrack>%s</soundTrack></audioConfig></TalkConfig></body>`,
				xml.Header, channel, duplex, mode, to, precision, length, track)),
		})
		return err
	}
	if err := begin(); err != nil {
		var refused *StatusError
		if !errors.As(err, &refused) || refused.Code != 422 {
			return err
		}
		// Someone else's talk was never ended.
		reset(ctx)
		if err := begin(); err != nil {
			return err
		}
	}
	defer func() { // also when it was cut short: the speaker must be free again
		end, cancel := context.WithTimeout(context.WithoutCancel(ctx), 2*time.Second)
		defer cancel()
		reset(end)
	}()
	half := length / 2
	samples := length + 1 // in one block: the first as it is, then two to a byte
	sound := resample(pcm, rate, to)
	began, sent := time.Now(), 0
	var coder adpcm
	for at := 0; at < len(sound); {
		var body []byte
		for range 4 {
			if at >= len(sound) {
				break
			}
			block := make([]int16, samples)
			at += copy(block, sound[at:])
			body = append(body, talkBlock(coder.encode(block), half)...)
			sent += samples
		}
		if err := c.sendNoReply(request{MsgID: msgIDTalk, ChannelID: channel, Class: classModernWithOffset, Extension: channelExtension(channel, "<binaryData>1</binaryData>"), Body: body, Binary: true}); err != nil {
			return err
		}
		// As fast as it is spoken, a quarter of a second ahead.
		if err := pause(ctx, time.Until(began.Add(time.Duration(sent)*time.Second/time.Duration(to)-250*time.Millisecond))); err != nil {
			return err
		}
	}
	return pause(ctx, 700*time.Millisecond)
}

func pause(ctx context.Context, d time.Duration) error {
	select {
	case <-ctx.Done():
		return ctx.Err()
	case <-time.After(max(d, 0)):
		return nil
	}
}

// talkBlock wraps one ADPCM block (its four bytes of state first) as the camera's own media format has it.
func talkBlock(block []byte, half int) []byte {
	size := uint16(len(block) + 4) //#nosec G115
	b := binary.LittleEndian.AppendUint32(nil, talkMagic)
	b = binary.LittleEndian.AppendUint16(b, size)
	b = binary.LittleEndian.AppendUint16(b, size)
	b = binary.LittleEndian.AppendUint16(b, 0x0100)
	b = binary.LittleEndian.AppendUint16(b, uint16(half/2)) //#nosec G115
	b = append(b, block...)
	for (len(b)-8)%8 != 0 {
		b = append(b, 0)
	}
	return b
}

func resample(in []int16, from, to int) []int16 {
	if from == to || len(in) < 2 || from <= 0 {
		return in
	}
	out := make([]int16, int(int64(len(in)-1)*int64(to)/int64(from)))
	for i := range out {
		at := float64(i) * float64(from) / float64(to)
		k := int(at)
		part := at - float64(k)
		out[i] = int16(float64(in[k])*(1-part) + float64(in[k+1])*part)
	}
	return out
}

// adpcm is IMA ADPCM as WAV files have it: a block starts with its first sample and step, then four bits a sample, the
// low half of each byte first.
type adpcm struct{ value, step int }

var (
	stepMoves = [8]int{-1, -1, -1, -1, 2, 4, 6, 8}
	steps     = [89]int{7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31, 34, 37, 41, 45, 50, 55, 60, 66, 73, 80, 88, 97, 107, 118, 130, 143, 157, 173, 190, 209, 230, 253, 279, 307, 337, 371, 408, 449, 494, 544, 598, 658, 724, 796, 876, 963, 1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066, 2272, 2499, 2749, 3024, 3327, 3660, 4026, 4428, 4871, 5358, 5894, 6484, 7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899, 15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767}
)

func (a *adpcm) encode(samples []int16) []byte {
	a.value = int(samples[0])
	out := binary.LittleEndian.AppendUint16(nil, uint16(samples[0])) //#nosec G115
	out = append(out, byte(a.step), 0)
	rest := samples[1:]
	for i := 0; i+1 < len(rest); i += 2 {
		low := a.next(int(rest[i]))
		out = append(out, low|a.next(int(rest[i+1]))<<4)
	}
	return out
}

func (a *adpcm) next(sample int) byte {
	step, code := steps[a.step], byte(0)
	off := sample - a.value
	if off < 0 {
		code, off = 8, -off
	}
	move := step >> 3
	for bit := byte(4); bit > 0; bit >>= 1 {
		if off >= step {
			code |= bit
			off -= step
			move += step
		}
		step >>= 1
	}
	if code&8 != 0 {
		move = -move
	}
	a.value = min(max(a.value+move, -32768), 32767)
	a.step = min(max(a.step+stepMoves[code&7], 0), len(steps)-1)
	return code
}
