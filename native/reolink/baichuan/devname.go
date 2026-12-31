package baichuan

import (
	"context"
	"encoding/xml"
	"strings"
)

// Name gives the camera's own name, as set in Reolink's app. Added for this launcher; not part of reolinkproxy.
func (c *Client) Name(ctx context.Context) (string, error) {
	if err := c.Login(ctx); err != nil {
		return "", err
	}
	msg, err := c.sendRequest(ctx, request{MsgID: msgIDGetDevInfo, Class: classModernWithOffset})
	if err != nil {
		return "", err
	}
	var body struct {
		Version struct {
			Name string `xml:"name"`
		} `xml:"VersionInfo"`
	}
	if err := xml.Unmarshal([]byte(strings.TrimRight(msg.XML, "\x00")), &body); err != nil {
		return "", err
	}
	return strings.TrimSpace(body.Version.Name), nil
}
