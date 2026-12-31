# Business rules

**Agreed** records settled behavior or a necessary financial invariant. **Proposed** records a candidate implementation or acceptance check. **Open** records a choice that can change behavior. Use the [decision register](DECISIONS.md) for approval and traceability.

## Identity, invitations, and permissions

**Agreed.** An application account and a financial participant are distinct. An unregistered friend can appear as a payer, split participant or settlement party. Link preexisting records only after invitation acceptance and the applicable ownership check. Match email-targeted invitations against verified email. Signing in or discovering an invitation alone grants no group access. A guest has no ordinary authenticated access. A guest confirmation link grants only its scoped settlement action. Keep actor identity distinct from payer, participant and recipient.

**Agreed.** The group creator is its first admin. All admins are peers. Active members may invite people and add guests without administrator approval. Admins may revoke invitations, manage roles and remove eligible members. Maintain at least one active admin while the group exists. Active members can add expenses and manage their own subject to locking. Group admins can manage other members' expenses under the same financial restrictions. Audit role, invitation and membership changes. Platform administration grants no inherent group role.

**Proposed.** Link a verified account to an existing participation identifier so splits, payers, settlements and audit references remain intact. Use an expiring single-use invitation tied to a particular participation record and apply link and membership activation atomically.

**Milestone 3.** An admin can issue a seven-day claim link for a specific verified Google email. Acceptance links the account to the designated guest participant ID. A name alone gives no proof of ownership. A competing claim or existing group membership causes a conflict, and the participant records are preserved. An invitation preview gives the group name and inviter. Acceptance grants access to current group details.

**Open O-02 / O-06.** Define exceptional recovery, authority for merging duplicate records and access to older financial history.

## Expense entry, money, and foreign exchange

**Agreed.** An expense has a description, positive amount and date. Notes and category are optional, with General as the default category. Use equal, exact or percentage splits, any eligible selected participants and one or more payers. A payer may be outside the split, and an actor may enter on behalf of another participant. Group payers and split participants must be eligible in that group. Both the payer sum and the split sum equal the expense total in their recorded currency. For converted expenses, each corresponding sum also equals the confirmed base total. Group net positions sum to zero.

**Agreed.** Use ISO currency codes and currency-specific minor units for money, exact integer minor units for stored amounts, and decimal arithmetic for rates and calculations needing fractional precision. Validate percentage totals and distribute residual minor units deterministically. A three-way equal split of 100 minor units produces 34, 33 and 33, under a stable tie rule. The server recomputes and checks financial allocations.

**Agreed.** A user selects a default currency. A group's base currency is chosen at creation and can change before financial transactions exist. Record the original amount and currency, the base amount and the confirmed conversion inputs and provenance. Support automatic reference rates, custom rates, and actual amount overrides. Confirm foreign-currency conversions before saving and preserve original and converted allocations. The analogous settlement confirmation includes the converted amount. Historical balances use stored conversions. Only an explicit, authorized and audited correction may change a recorded expense conversion.

**Milestone 6.** Use Frankfurter v2 for historical automatic rates. Display the actual observation date and identify a cached rate used during provider unavailability. An automatic rate must be from the transaction date or the preceding seven calendar days. For a future transaction or when no eligible observation is available, offer a custom rate or the actual base-currency amount. Convert the original total once using half-even rounding to base minor units. Allocate the rounded base total separately across payers and split participants by original minor-unit weight, using largest remainder with ascending participant UUID ties. An individual converted line can be zero. The transaction total must remain positive.

Review is explicit and creates a 15-minute quote scoped to the member, group, currencies, date and original amount. A saved expense revision or payment report keeps that conversion and its base amounts even after rate refresh or quote expiry. A payment receipt applies the saved base amount once. Reversal undoes exactly the booked amount and original allocations. Group balances stay in base currency. A permitted metadata edit can retain the original snapshot.

**Milestone 4.** In the base currency, equal and percentage splits allocate whole minor units by largest remainder, using ascending participant UUID for ties. Percentages accept up to six decimal places and must sum exactly to 100%. A small expense can yield a zero rounded share. For an exact split, the submitted shares must equal the total. Each payer contributes a positive amount, and payer amounts independently equal the total. Current group members can read group expenses and notes, including expenses entered before they joined or claimed a guest record.

## Balances, bilateral debts, and simplification

**Agreed.** Read financial source records on demand. For each member in a group base currency:

> net = amount paid − expense shares + confirmed payments sent − confirmed payments received

Positive means receivable. Negative means payable. Pending or rejected reports have no financial effect. Maintain an original bilateral view alongside a group-level simplification view. Simplification is on by default. An admin may change it and the change is audited. Compute suggested payments dynamically with greedy priority queues keyed by debtor and creditor balances. Preserve member nets and underlying records. The greedy strategy does not guarantee the globally smallest number of transfers.

**Agreed.** A settlement belongs to one context. Friend summaries can show group and direct breakdowns and totals per currency. Never combine different currencies into one amount or use another group's or a direct-context balance to discharge a group obligation.

### Original debt allocation and mode switching

For each expense, subtract each participant's split share from the amount they paid. Match its net debtors and creditors in ascending participant UUID order. Combine the resulting debts across expenses and net debts that point in opposite directions.

A simplified payment reduces the shortest available directed debt path from payer to recipient, breaking ties by ascending participant UUID. Reduce each leg by the amount the path can carry, then repeat for any amount left over. Any remaining amount becomes a reverse debt from the recipient to the payer. A payment entered against an original debt reduces that debt directly.

Suppose A owes B 100 and B owes C 100. A pays C 60 on a simplified suggestion. Once C confirms, 60 is applied to each leg. Turning simplification off still shows A owing B 40 and B owing C 40. B's net remains zero. The remaining original debts block B from leaving.

Confirmed allocations remain fixed through expense edits and mode changes. A balance or mode change makes a pending report stale. The recipient may reject it or the payer may withdraw it and enter a fresh report. Switching modes changes the suggested payment choices and preserves the original debts and net positions. Outstanding original debts, including cycles with a zero net, count for departure and archiving.

## Settlement lifecycle

| Agreed action | Effect |
| --- | --- |
| Payer reports a full or partial payment | Pending until the recipient confirms. |
| Registered recipient records receipt | Confirmed immediately. |
| Registered recipient confirms a pending report | Apply the payment once in the same transaction as confirmation. |
| Recipient rejects | Record rejection and leave outstanding balances unchanged. No time-based automatic confirmation. |
| Guest acts through a scoped link | Record the link-based acknowledgement and its provenance. |
| Group admin acknowledges receipt for an unregistered recipient | Allowed, including when the admin was the payer. Identify the actor and explicitly flag the self-confirmation in activity. A registered recipient confirms personally, including an admin acting as the actual recipient. |
| Correct a confirmed payment | Use a controlled and auditable reversal. Preserve the original payment history. |

Payment occurs outside the application. The ledger keeps the recorded method, amount, currency, actor and timestamps. The payer can withdraw a pending report. The payer or an active group admin can issue a seven-day, single-use guest receipt link. Its preview shows the payer name and amount in the payment currency. The guest explicitly confirms or rejects receipt. Group members can view the current ledger in its base currency. Current group members and established direct ledger parties can view the authorized activity history. Payment reference fields are deferred.

Either registered party can request a full reversal. The other registered party can approve or reject. When the other party is a guest, the decision can come through a scoped guest link or from an active admin other than the requesting party. Approval applies the exact inverse of the original confirmed amount and allocations once. A pending reversal blocks affected departure and archive. A reversal requires an active context and active participants, including anyone touched by the original allocation.

## Departure, modifications, archive, and delete

**Agreed.** Voluntary leave and normal admin removal have the same financial checks. Every affected original debt and pending payment or reversal must be resolved in either simplification mode. The last active admin must arrange a replacement before departing. Preserve the historical participant ID and prevent new participation after departure. Departed members regain access on rejoin. Check eligibility and record departure within the same transaction boundary used by expense and settlement writes.

**Agreed.** Subject to permissions, financial edits are possible on unpaid, partially settled and fully settled expenses while relevant participants are active. A departed payer or participant financially locks the expense. Admins cannot bypass a lock. Confirmed settlements remain separate from expense edits. Record changes in activity and notify affected members. Authorized non-financial edits can be made to a departure-locked expense in an active group. Archived groups are read-only until restored.

**Agreed.** Archive only when all obligations are settled and there are no pending settlements. Admins can restore archived groups and delete empty groups. Groups with financial history cannot be deleted through ordinary group management. The group directory uses active and archived views. Account deletion and privacy requests use a separate workflow.

**Milestone 5.** The date, amount, currency, payers and split stay locked after an affected participant departs, including if they rejoin. An authorized editor can still update the description, category and notes in an active group. Active admins can restore archives. Expense and group deletion remain open under O-03.

## Direct expenses and privacy

**Agreed.** Friends can record direct expenses without creating a group. Each correction, settlement, balance and export remains within the authorized direct context. Friend views aggregate only permitted records and provide context breakdowns.

**Milestone 4.** Two registered friends share one stable direct expense context. The first successful expense sets its base currency. Either friend can record expenses, the author can edit an expense, and both can view it. If the friendship ends, both retain read-only access and writes resume when they reconnect. The direct context is independent of group roles, membership and expenses.

**Milestone 5.** Direct balances and settlements stay in the registered pair's context. A direct payer can report a payment and a direct recipient can acknowledge it. Reversal uses the same personal approval rules. Both accounts retain read access if the friendship ends, and writes require an active friendship. Direct guest rules and broader disclosure remain open under O-05 and O-06. [Security](SECURITY.md)
