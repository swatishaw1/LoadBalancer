package com.LB.loadbalancer.factory;

import lombok.Getter;
import org.springframework.beans.factory.annotation.Value;

@Getter
public class AutomaticSelectionProperties{

    @Value("${automatic-selection.enabled}")
    private boolean enabled;

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }
}