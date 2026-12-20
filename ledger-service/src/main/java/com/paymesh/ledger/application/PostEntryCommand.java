package com.paymesh.ledger.application;

import com.paymesh.ledger.domain.Posting;
import java.util.List;

public record PostEntryCommand(String reference, String description, List<Posting> postings) {}