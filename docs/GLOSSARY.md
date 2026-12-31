# Glossary

| Term | Meaning |
| --- | --- |
| Account | Registered application identity linked to a Google OpenID Connect identity. |
| Actor | Account, authorized guest link or system process responsible for an action. May differ from the financial parties. |
| Active member | Current group participant eligible for group operations according to role and account status. |
| Admin / member | The two group roles. The creator starts as an admin and retains ordinary admin privileges. |
| Platform admin | Platform-level role for restricted abuse and account operations. Group access follows group authorization. |
| Guest | Unregistered financial participant, including name-only and email-invited people. This describes account linkage. |
| Invitation | Scoped offer to join and, if applicable, link an existing guest participation record. |
| Guest confirmation link | Scoped way to acknowledge a guest settlement without ordinary group access. |
| Payer / recipient | The party sending money and the party receiving money, respectively. An expense payer funds the purchase. A settlement payer reports or makes an external payment. |
| Split share | The part of an expense attributed to a participant. |
| Group base currency | Currency for a group's financial balance and settlement accounting. |
| Original currency | Currency of the recorded purchase or external payment. |
| Minor unit | Smallest configured unit of a currency, such as paise for INR. |
| Conversion snapshot | Confirmed original and base amounts, method, rate and relevant source/date captured with a finance record. |
| Net position | Amount paid less amount allocated to the participant, plus confirmed payments sent and less confirmed payments received. |
| Bilateral obligation | Outstanding directed amount between two participants inside one context and currency. Exact accounting with simplified payments is open. |
| Original debt view | View of unsimplified obligations. Precise allocation after confirmation of a simplified payment is open. |
| Simplified suggestion | A computed group payment proposal that preserves everyone’s net position and can choose a different counterparty. |
| Direct context | Financial boundary for expenses and settlements outside groups between friends. Its storage and claim model are open. |
| Settlement | Record of a payment made externally, with acknowledgement state and provenance. |
| Reversal | Controlled correction of a confirmed settlement with durable history and an auditable inverse effect. |
| Financial lock | Restriction protecting amounts, liabilities and conversions from edits, including when a payer or split participant departs. |
| Archive / hide | Archive makes an eligible group read-only for its members. Hide changes only one person's dashboard. |
| Transactional outbox | Event records written with the business transaction and delivered asynchronously with repeat-safe processing. |
| Idempotency key | Caller-provided write key used to identify retries of the same financial operation. |
| RPO / RTO | Recovery point objective for possible data loss and recovery time objective for time to restore service. |
