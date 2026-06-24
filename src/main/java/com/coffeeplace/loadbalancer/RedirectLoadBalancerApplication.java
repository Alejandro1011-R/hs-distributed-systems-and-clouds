package com.coffeeplace.loadbalancer;

import picocli.CommandLine;

public final class RedirectLoadBalancerApplication {
    private RedirectLoadBalancerApplication() {
    }

    public static void main(String[] args) {
        int exitCode = new CommandLine(new RedirectLoadBalancerCommand()).execute(args);
        System.exit(exitCode);
    }
}
