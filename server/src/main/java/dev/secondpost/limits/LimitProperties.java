package dev.secondpost.limits;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * How much one tenant may ask for.
 *
 * @param messages for sending messages
 * @param other for everything else
 */
@ConfigurationProperties("secondpost.limits")
record LimitProperties(Rate messages, Rate other) {

    /**
     * A bucket that fills up slowly and that each request takes one from.
     *
     * @param perSecond what is added
     * @param burst how much is in it at most
     */
    record Rate(int perSecond, int burst) {

        Rate {
            if (perSecond < 1 || burst < 1) {
                throw new IllegalArgumentException("A rate that allows nothing makes no sense");
            }
        }
    }
}
