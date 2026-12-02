# Email

::: warning ReARM Pro only
Email delivery is configured in the global administrator's **System Settings**. ReARM Community
Edition has no way to set it: the System Settings form is shown in CE, but saving it fails, and a
ReARM CE installation sends no email.
:::

ReARM sends email through one instance-wide provider: an SMTP server or SendGrid.

## What is called

- **SMTP**: the SMTP server, port, user name and password set in System Settings, with STARTTLS or
  SSL when set there.
- **SendGrid**: the SendGrid API (`api.sendgrid.com`), with the SendGrid API key set in System
  Settings.

Until a provider is chosen (the setting reads `UNSET`), ReARM sends no email.

## When

- an invitation to an organization, to the invited address, and a notice to the organization's
  administrators;
- a notice to the organization's administrators when a user joins;
- a link to verify an email address, and a notice to the old address when a user changes it;
- the test email of System Settings, to the global administrator who asks for it;
- emails of release triggers that name users;
- [notifications](../configure/notifications) to an **Email** channel, one per event or as digests.

## What data leaves ReARM

The recipient addresses, the sender address and name, the subject and the body of each email. The
body depends on the email: an invitation carries the organization's name and the invitation link,
and a notification carries the event it reports (for example the vulnerability, the release and the
component). The provider receives all of it.

## Configure or disable

A global administrator opens **System Settings** (the settings icon in the top bar, "Global Admin
Settings") and, under **Configure Sending Emails** (on first setup; afterwards the edit icon, **Change
Email Sending Configuration**), sets:

- **Email Provider**: `SMTP` or `SENDGRID`;
- **From Email Address**;
- for SendGrid, the **SendGrid Key**;
- for SMTP, the **Sender Name**, **SMTP Authentication User Name**, **SMTP Password**, **SMTP
  Hostname**, **SMTP Port**, **Require STARTTLS** and **SSL on Connection**.

The SendGrid key and the SMTP password are stored encrypted. The provider cannot be set back to
`UNSET` once chosen. To stop notification emails, remove or disable the Email channels under
**Organization Settings -> Integrations**.
