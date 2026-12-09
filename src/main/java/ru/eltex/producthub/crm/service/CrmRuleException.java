package ru.eltex.producthub.crm.service;

import ru.eltex.producthub.crm.domain.CrmData.Company;

public class CrmRuleException extends RuntimeException {

    private final String code;
    private final Company match;

    public CrmRuleException(String code) {
        this(code, null);
    }

    public CrmRuleException(String code, Company match) {
        super(code);
        this.code = code;
        this.match = match;
    }

    public String code() {
        return code;
    }

    public Company match() {
        return match;
    }
}
