# Absent cloud

The small server behind "Edit together" and the optional cloud answers of the assistant. It runs in your own free Cloudflare account.

## Set it up

1. In Cloudflare open Workers & Pages, create a Worker and connect this repository.
2. In the Worker open Settings, Build. Set the production branch to `puppet-pins-3d-catalog` and the root directory to `/cloud`. Leave the deploy command as `npx wrangler deploy`.
3. Start a build. When it is green, copy the address that ends in `workers.dev` from the Domains tab and paste it into the app, in Edit together or in the assistant under Cloud answers.

Or from a computer with Node.js: `npm install`, then `npx wrangler deploy` in this folder.

Optional: only let people with a code use your server. In Cloudflare open the Worker, Settings, Variables and Secrets, add a **Secret** named `ACCESS_CODE`, and type the same code into the app.

## What the server can and cannot see

- Rooms: encrypted data, the number of people, message sizes, times and network addresses. It cannot read projects, chat, names, pictures or cursors, because the keys are made on the devices and never sent to it.
- Assistant: the question, the names of the layers and matching effect names, after email addresses, phone numbers, card numbers, passwords and keys are hidden. Cloudflare's AI models need to read this to answer.
- Talking to the AI: what you type, the names and times of layers, and small pictures of the frame when the AI looks at it. They go to the AI model on Cloudflare and are not kept.
- To share the free amount fairly it counts requests per person for a day. The count is stored under a scrambled form of the network address and deleted after 24 hours. Nothing else is written to storage, and its logs are switched off. Messages are passed on from memory and then gone.

## Protection

- AES-256-GCM for every message, with a counter, so a copied or changed message is ignored.
- The room code has 120 random bits. Knowing the code is not enough: the host lets every person in and compares a six-digit number.
- The session key is random and changes whenever somebody joins, leaves or is removed.
- Only the host can remove people or end a room, and nobody can take a room over.
- Limits on people, message size, speed, total data and time, and web pages cannot connect.
- There is no master key, no admin page and no remote command. The assistant can only answer with a fixed list of editing steps, which the app checks again and shows before doing them.

Nobody can promise that software has no mistakes. The code is open and `npm test` runs attack tests against it. Someone who is let into a room can always take a screenshot.

## Cost

The free Cloudflare plan is enough for normal use. It includes a daily amount of AI; when it is used up, the assistant goes on working on the device.
