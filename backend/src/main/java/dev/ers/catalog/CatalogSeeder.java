package dev.ers.catalog;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import dev.ers.config.ErsProperties;

/**
 * An empty catalogue gets two example events (ERS_SEED_CATALOG, on by default):
 * <ul>
 * <li>card-swipe on EDS's topic card-swipes. v1 is what EDS's generator writes; v2 adds holderName and cardNetwork.</li>
 * <li>card-swipe-approved on a new topic card-swipes-approved: the swipes EDS approved, published by EDS.</li>
 * <li>account-opened on a new topic accounts.</li>
 * </ul>
 */
@Component
class CatalogSeeder implements ApplicationRunner {

	private static final Logger log = LoggerFactory.getLogger(CatalogSeeder.class);

	private final CatalogService catalog;
	private final ErsProperties props;

	CatalogSeeder(CatalogService catalog, ErsProperties props) {
		this.catalog = catalog;
		this.props = props;
	}

	public static final String APPROVED_DESCRIPTION = "A card swipe EDS validated and approved (no full card number: EDS never keeps one)";

	/** card-swipe-approved v1: EDS keeps only a hash and the last 4 digits of a card, so that is what it publishes. */
	public static final List<FieldSpec> APPROVED_V1 = List.of(
			new FieldSpec("swipeId", FieldType.STRING, true, false, "EDS's id for the swipe: the same id means the same swipe"),
			new FieldSpec("eventId", FieldType.STRING, true, false, "eventId of the card-swipe event"),
			new FieldSpec("cardLast4", FieldType.STRING, true, false, "Last 4 digits of the card"),
			new FieldSpec("amount", FieldType.NUMBER, true, false, "Amount charged"),
			new FieldSpec("currency", FieldType.STRING, true, false, "ISO 4217 code, e.g. INR"),
			new FieldSpec("merchant", FieldType.STRING, true, false, "Merchant name"),
			new FieldSpec("merchantCategory", FieldType.STRING, false, false, "Merchant category code (MCC)"),
			new FieldSpec("terminalId", FieldType.STRING, false, false, "Card terminal"),
			new FieldSpec("swipedAt", FieldType.TIMESTAMP, true, false, "When the card was swiped"),
			new FieldSpec("approvedAt", FieldType.TIMESTAMP, true, false, "When EDS approved it"));

	@Override
	public void run(ApplicationArguments args) {
		if (!props.seedCatalog() || catalog.count() > 0) {
			return;
		}
		try {
			seed();
		}
		catch (RuntimeException e) {
			// Kafka down at start-up: the catalogue stays empty and an admin can add events later.
			log.warn("Could not seed the example events: {}", e.getMessage());
		}
	}

	private void seed() {
		var v1 = List.of(
				new FieldSpec("eventId", FieldType.STRING, true, false, "Unique id of the swipe"),
				new FieldSpec("cardNumber", FieldType.STRING, true, true, "Full card number (PAN)"),
				new FieldSpec("expiry", FieldType.STRING, false, true, "Card expiry, MM/YY"),
				new FieldSpec("amount", FieldType.NUMBER, true, false, "Amount charged"),
				new FieldSpec("currency", FieldType.STRING, true, false, "ISO 4217 code, e.g. INR"),
				new FieldSpec("merchant", FieldType.STRING, true, false, "Merchant name"),
				new FieldSpec("merchantCategory", FieldType.STRING, false, false, "Merchant category code (MCC)"),
				new FieldSpec("terminalId", FieldType.STRING, false, false, "Card terminal"),
				new FieldSpec("timestamp", FieldType.TIMESTAMP, false, false, "When the card was swiped"));
		catalog.create("card-swipe", "card-swipes", "A card swiped at a merchant terminal (the events EDS validates)",
				v1, "First version: the fields EDS reads", "ers");
		var v2 = new java.util.ArrayList<>(v1);
		v2.add(new FieldSpec("holderName", FieldType.STRING, false, true, "Name printed on the card"));
		v2.add(new FieldSpec("cardNetwork", FieldType.STRING, false, false, "VISA, MASTERCARD, RUPAY, …"));
		catalog.addVersion("card-swipe", v2, "Adds holderName and cardNetwork (both optional)", "ers");

		catalog.create("card-swipe-approved", "card-swipes-approved", APPROVED_DESCRIPTION, APPROVED_V1,
				"First version: what EDS publishes for every swipe it approves", "ers");

		catalog.create("account-opened", "accounts", "A customer opened a new account", List.of(
				new FieldSpec("accountId", FieldType.STRING, true, false, "New account number"),
				new FieldSpec("customerName", FieldType.STRING, true, true, "Account holder"),
				new FieldSpec("branch", FieldType.STRING, true, false, "Branch code"),
				new FieldSpec("accountType", FieldType.STRING, true, false, "SAVINGS or CURRENT"),
				new FieldSpec("openedAt", FieldType.TIMESTAMP, true, false, "When it was opened")),
				"First version", "ers");
		log.info("Seeded the example events card-swipe (v1, v2), card-swipe-approved (v1) and account-opened (v1)");
	}
}
