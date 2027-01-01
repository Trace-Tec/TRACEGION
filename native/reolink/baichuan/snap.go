package baichuan

import (
	"context"
	"encoding/xml"
	"errors"
	"fmt"
	"strconv"
)

func channelExtension(channel uint8, more string) []byte {
	return []byte(fmt.Sprintf(`%s<Extension version="1.1">%s<channelId>%d</channelId></Extension>`, xml.Header, more, channel))
}

// Snap asks the camera for a picture (JPEG) of what it sees now, small. Added for this launcher; not part of reolinkproxy.
func (c *Client) Snap(ctx context.Context, channel uint8) ([]byte, error) {
	if err := c.Login(ctx); err != nil {
		return nil, err
	}
	told, stop := c.Subscribe(msgIDSnap)
	defer stop()
	num := c.reserveMessageNumber()
	first, err := c.roundTripRequestWithReservedMsgNum(ctx, request{
		MsgID:     msgIDSnap,
		MsgNum:    num,
		ChannelID: channel,
		Class:     classModernWithOffset,
		Extension: channelExtension(channel, ""),
		Body:      []byte(fmt.Sprintf(`%s<body><Snap version="1.1"><channelId>%d</channelId><logicChannel>0</logicChannel><time>0</time><fullFrame>0</fullFrame><streamType>sub</streamType></Snap></body>`, xml.Header, channel)),
	})
	if err != nil {
		return nil, err
	}
	if err := first.success(); err != nil {
		return nil, err
	}
	size, err := strconv.Atoi(tag(first.XML, "pictureSize"))
	if err != nil || size <= 0 || size > 8<<20 {
		return nil, errors.New("no picture")
	}
	out := make([]byte, 0, size)
	for len(out) < size {
		select {
		case msg := <-told:
			if msg.Header.MsgNum == num && msg.Binary {
				out = append(out, msg.Payload...)
			}
		case <-c.closed:
			return nil, c.closeErr.get()
		case <-ctx.Done():
			return nil, ctx.Err()
		}
	}
	return out[:size], nil
}
