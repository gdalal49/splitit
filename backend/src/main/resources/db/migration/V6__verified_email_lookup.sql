create index provider_identities_google_verified_email on provider_identities (lower(verified_email collate "C"))
    where provider = 'google' and verified_email is not null;
