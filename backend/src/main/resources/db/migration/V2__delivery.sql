-- How an approved registration moves its events: through ERS's API (ERS) or straight to and from Kafka (DIRECT).
-- Existing registrations keep going through ERS.
ALTER TABLE registration
    ADD COLUMN delivery varchar(8) NOT NULL DEFAULT 'ERS' CHECK (delivery IN ('ERS', 'DIRECT'));
