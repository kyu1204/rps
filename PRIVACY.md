# Privacy

RPS has no server, no analytics and no ads. Nothing is sent to the developer.

## What RPS keeps, on your Quest only

- Your PlayStation account ID (a number), which the PS5 needs to link a device. You sign in on Sony's own page: RPS does not read or store your password.
- A PlayStation sign-in token, while Settings › PS5 › Play over the internet is on. RPS uses it to ask Sony for a connection to your PS5 when you are away from home.
- Your PS5's name, its address on your network and the keys from linking.
- Your settings and where you put the screen.
- A log of what the app did (linking, streams, controllers) for troubleshooting, in `Android/data/app.rps/files/events.log`.

## Where data goes

- To Sony's sign-in servers, when you sign in.
- To your PS5, over your home network.

When you play over the internet:

- To Sony's PlayStation Network servers, which wake your PS5 and pass the network addresses of your Quest and your PS5 to each other. RPS sends them the sign-in token for this.
- To public STUN servers (run by Google and the Moonlight project), which tell RPS the public address of the network your Quest is on. They see that address and nothing else.
- To the router your Quest is behind, which RPS asks to open a port (UPnP) where the router supports it.
- To your PS5, directly over the internet. The game stream does not pass through a server.

## Permissions

- Nearby devices, only when you turn on Settings › Controller › DualSense haptics: RPS sends the PS5's haptic feedback to your DualSense over Bluetooth. It does not look for other devices.

## Removing it

- Settings › PS5 › Unlink this PS5 removes the PS5 and its keys.
- Turning off Settings › PS5 › Play over the internet deletes the sign-in token.
- Uninstalling RPS, or clearing its data in the Quest's settings, removes everything.

Questions: [open an issue](https://github.com/kyu1204/rps/issues).
