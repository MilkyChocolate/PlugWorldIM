# Windows client and integration evidence

**Jia (nilesthump) · PW-10 · Individual contribution**

[Five-stage working notes](README.md) · [Windows acceptance results](../../acceptance.md) · [Tested revision](https://github.com/MilkyChocolate/PlugWorldIM/commit/4348f3c5010f2f5e00b8eaf3d4ea641149834c05)

## Report contribution

A user added a friend and saw the contact immediately. After an offline restart, the contact was gone. The friend list on screen contained one person, while the local SQLite database contained no friend and no direct conversation. The client had treated a successful network response as proof that the contact would survive a restart.

I changed the Windows client to check the active account and the direct conversation ID before saving the snapshot. A manual refresh updates the local list without moving the incremental sync cursor. This matters when a response arrives after a user switches accounts, or when the next sync page contains changes the refresh did not cover. The [offline recovery test](https://github.com/MilkyChocolate/PlugWorldIM/issues/22#issuecomment-7701789912) recovered both the contact and the original conversation. That early test used real HTTPS, WSS and SQLite with simulated desktop IPC and credential storage.

A second problem surfaced when a message timed out. The server could have committed it even though the client showed a failure. Comparing message text would merge legitimate repeated messages. I kept the original conversation and request IDs on the sending connection so that a late confirmation could update the existing row. I also kept retries under the user's control. During review, we found that a failed retry could erase the record of the original send. A [regression test](https://github.com/MilkyChocolate/PlugWorldIM/pull/69) reproduced that failure. All 15 flow tests passed after the correction.

## Five decisions and their evidence

I used Codex (GPT-6) for analysis, implementation and review. The table pairs its contributions with the decisions I took responsibility for. Each commit links to a specific change in the project.

| Phase | AI assistance | Engineering decision and check | Evidence |
| --- | --- | --- | --- |
| Requirements | Identified missing tooling, access and build evidence. | I scoped the first inventory to read-only checks and kept candidate results separate from merged work. | [e0730ad](https://github.com/MilkyChocolate/PlugWorldIM/commit/e0730adcc21e72bb17b817fc0217e4ce504ac0d4) · [PR 10](https://github.com/MilkyChocolate/PlugWorldIM/pull/10) |
| Design | Constructed a case where a newer update for one member could mask a change to another. | I included the affected member in the version comparison and allowed the two notification types to restore their respective snapshots independently. Eleven local SQLite cases covered ordering and rollback. | [9c90f0f](https://github.com/MilkyChocolate/PlugWorldIM/commit/9c90f0f44375efc361899726520f4fa07d935d0b) · [PR 43](https://github.com/MilkyChocolate/PlugWorldIM/pull/43) |
| Implementation | Traced the discrepancy between the contact list and SQLite and checked late responses. | I kept the existing schema and saved the validated friend list before displaying it. The recovery check reopened the same conversation offline. | [5af5b47](https://github.com/MilkyChocolate/PlugWorldIM/commit/5af5b471708cd4470bb63a9ffd83f4a7e5ad599c) · [PR 59](https://github.com/MilkyChocolate/PlugWorldIM/pull/59) |
| Testing and review | Identified the loss of the first send record during a failed retry. | I preserved its identity and tested late confirmations separately from dropped ones. The 15 flow tests were part of the 99 client tests on that revision. | [8321523](https://github.com/MilkyChocolate/PlugWorldIM/commit/83215239ecacfce447186a7c6d7a0a783d027c09) · [PR 69](https://github.com/MilkyChocolate/PlugWorldIM/pull/69) |
| Delivery | Checked workflow dependencies, checksums and artifact handling. | I connected the existing Java verification script to pull requests and main. Both roles use the same packaged JAR. The workflow retains counts and digests for 14 days. | [245eb90](https://github.com/MilkyChocolate/PlugWorldIM/commit/245eb9004303ff84f953b3ddf42dc1698a2b51cb) · [PR 71](https://github.com/MilkyChocolate/PlugWorldIM/pull/71) |

## What the installed application proved

I tested the NSIS installation against the six services at the same revision, [4348f3c](https://github.com/MilkyChocolate/PlugWorldIM/commit/4348f3c5010f2f5e00b8eaf3d4ea641149834c05). Windows UI Automation drove the installed application. Test peers used the actual HTTPS and WSS interfaces. The [acceptance log](https://github.com/MilkyChocolate/PlugWorldIM/issues/88#issuecomment-7739384518) records the hashes, commands, failed checks and retests.

- **Lost acknowledgement.** The server committed sequence 3. A temporary proxy dropped the first success response and delayed the other ways the application could learn of the commit. The client stayed at position 2 until the user retried. Both acknowledgements identified the same message, sequence and creation time. The database contained one message and one published event. The client displayed one bubble.
- **Failed transaction.** A targeted Outbox failure closed the connection with code 1011. The message count and event count stayed at three each. The next sequence remained 4.
- **Recovery.** While the client was offline, the peer sent messages 4 through 6. The first reconnect filled the gap. A second sync left six distinct messages and the same continuous position of 6.

All six acceptance scenarios passed for this build. The [test record](../../acceptance.md) distinguishes the eight selected interface tests from the database outage test that was left out. It also documents a residual history warning and a certificate compatibility issue with Python's strict verification mode.

## Contribution boundary

I integrated the [Windows application and shared SDK](https://github.com/MilkyChocolate/PlugWorldIM/pull/47), added [group creation and invitations](https://github.com/MilkyChocolate/PlugWorldIM/pull/54), preserved [unsent drafts during session renewal](https://github.com/MilkyChocolate/PlugWorldIM/pull/66) and protected [the local group cache after confirmed writes](https://github.com/MilkyChocolate/PlugWorldIM/pull/82). I also connected Java verification to CI and ran client acceptance against the team's services. The server and deployment work belongs to its respective authors.

At the tested revision, 17 non-merge commits carried my author name. Eight of those touched the client tree or CI workflows. These counts describe the scope of the Git history. They do not measure effort.

```sh
git rev-list --no-merges --author="^nilesthump " --count 4348f3c
git rev-list --no-merges --author="^nilesthump " --count 4348f3c -- clients .github/workflows
```

## Presentation excerpt

> Imagine sending a message, waiting fifteen seconds and seeing a failure. Would you press Retry? The server might already have saved your message. To test that case, we dropped the first acknowledgement after the server committed the message. The automated test clicked Retry in the Windows client, sending the same request again. The second acknowledgement carried the same message ID, sequence number and timestamp. I checked three places. The conversation showed one bubble. The database held one message. The Outbox held one event. Then I tested the opposite case by making the Outbox write fail. This time the transaction rolled back. No message appeared, and the next sequence number stayed available. Those two tests tell us when a retry is safe and what a failed send means.
