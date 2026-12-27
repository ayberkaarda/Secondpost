package dev.secondpost.messages;

import dev.secondpost.messages.Activity.DayActivity;
import dev.secondpost.tenants.Caller;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/activity")
class ActivityController {

    private final Activity activity;

    ActivityController(Activity activity) {
        this.activity = activity;
    }

    /** What became of the deliveries that were created in the last 24 hours, by endpoint and hour. */
    @GetMapping
    DayActivity day(@AuthenticationPrincipal Caller caller) {
        return activity.day(caller.tenant());
    }
}
