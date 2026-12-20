package com.paymesh.ledger.domain;

/**
 * The normal side is the side that increases the balance. Liabilities and
 * revenue grow with credits; assets grow with debits.
 */
public enum AccountType {
    /** Wallet balance we owe a customer. */
    CUSTOMER(Direction.CREDIT),
    /** Collected money we owe a merchant until payout. */
    MERCHANT(Direction.CREDIT),
    /** Our fee income. */
    PLATFORM_FEE(Direction.CREDIT),
    /** Money a PSP has collected for us and not yet settled. */
    PSP_CLEARING(Direction.DEBIT);

    private final Direction normalSide; //remember which accounts increase through debit and which through credit

    AccountType(Direction normalSide) {
        this.normalSide = normalSide;
    }

    public Direction normalSide() {
        return normalSide;
    }
}