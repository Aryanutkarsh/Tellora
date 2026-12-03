# How Tellora Sends Files Without the Internet

*4 December 2026*

## The short answer

Wi-Fi and the internet are two different things. Wi-Fi is a short-range radio link between devices in the same place. The internet is a separate connection from your router to your provider. Tellora sends a file over the Wi-Fi radio straight from the phone to the computer, so it never uses the provider's line or your mobile data.

## First principles

A network is just devices that can send each other messages. Everything below follows from four facts.

1. **Radio carries the bits.** Wi-Fi turns data into radio waves at 2.4 or 5 GHz. Any device within a few metres can send and receive them, like voices in a room.
2. **The router is a local switchboard.** It passes messages between the devices connected to it. Reaching the internet is a separate job it does only when a message is addressed outside your home.
3. **Every device gets a local address.** The router hands out numbers such as 10.104.218.183 (phone) and 10.104.218.184 (Mac). These work only inside your network, like room numbers in a building.
4. **The address decides the route.** A message to a local address goes straight to that device. Only messages to outside addresses, such as youtube.com, go out through the provider's cable.

![The file stays inside your home network and never reaches the internet](images/file-transfer-path.svg)

Tellora always sends to the Mac's local address, so the router keeps the file inside your home.

## What Tellora does, step by step

A transfer is a conversation between two programs that only need each other's local address.

1. **Listen.** The Mac app waits for a connection on port 8765, like a shop with its door open.
2. **Find.** The phone tries the Mac's last address, then asks every nearby local address "is Tellora here?" until the Mac answers. This takes a few seconds.
3. **Prove identity.** At pairing, the QR code gave both devices the same 32-byte secret. On every connection each side proves it holds the secret without sending it, so a stranger on the same Wi-Fi can't pretend to be your Mac.
4. **Lock the channel.** Both sides turn the secret into fresh AES-256 keys for this connection. Everything after that is encrypted, including the file.
5. **Offer.** The sender announces the file's name and size. The receiver replies with how many bytes it already has: 0 for a new file, more when resuming.
6. **Send in chunks.** The file goes in 256 KB pieces and is never loaded whole. The receiver confirms every 1 MB, and the sender keeps at most 4 MB unconfirmed so neither side is flooded.
7. **Check.** The sender sends a SHA-256 fingerprint of the whole file. The receiver fingerprints what it saved; if one bit differs, the file is rejected.
8. **Save.** The Mac puts it in Downloads › Tellora; the phone in Download/Tellora.

If the Wi-Fi drops halfway, both sides keep their progress, and the transfer resumes from the same byte after reconnecting.

## On the phone's hotspot: the phone is the network

With the hotspot on, the phone plays the router's part itself. It broadcasts its own Wi-Fi ("Sheep"), gives the Mac a local address such as 10.63.122.245, and passes messages between them.

The phone is also the Mac's way to the internet, through mobile data. But the file is addressed to a device on the hotspot's own local network, so it goes over the hotspot radio and never touches mobile data. Your data balance doesn't change, however large the file.

## Try it yourself

1. Unplug the internet cable from your router, or turn off mobile data if you use the phone's hotspot. Keep the router or hotspot itself on.
2. On the Mac, open any website. It fails, because there's no internet.
3. Send a file with Tellora. It still arrives, at the same speed.

Speed depends only on the Wi-Fi radio between the devices, not on your internet plan. That's why large files move faster than an upload to a cloud service would.

| Action | Needs internet? |
| --- | --- |
| Sending files, either way | No |
| Notifications, calls, clipboard, Ring Phone | No |
| Pairing with the QR code | No |
| Downloading or updating the Tellora apps | Yes, once |
