package baichuan

import (
	"context"
	"encoding/xml"
	"fmt"
)

// Move turns the camera: up, down, left or right until "stop". Added for this launcher; not part of reolinkproxy.
func (c *Client) Move(ctx context.Context, channel uint8, command string, speed int) error {
	if err := c.Login(ctx); err != nil {
		return err
	}
	body := fmt.Sprintf(`%s<body><PtzControl version="1.1"><channelId>%d</channelId><speed>%d</speed><command>%s</command></PtzControl></body>`, xml.Header, channel, speed, command)
	_, err := c.sendRequest(ctx, request{
		MsgID:     msgIDPTZControl,
		ChannelID: channel,
		Class:     classModernWithOffset,
		Extension: []byte(fmt.Sprintf(`%s<Extension version="1.1"><channelId>%d</channelId></Extension>`, xml.Header, channel)),
		Body:      []byte(body),
	})
	return err
}
