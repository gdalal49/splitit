package app.expenses.finance;

import java.util.UUID;

import app.expenses.identity.CurrentAccount;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class DashboardController {
    private final DashboardService dashboard;

    DashboardController(DashboardService dashboard) {
        this.dashboard = dashboard;
    }

    @GetMapping("/dashboard")
    DashboardService.View load(@CurrentAccount UUID actor) {
        return dashboard.load(actor);
    }
}
