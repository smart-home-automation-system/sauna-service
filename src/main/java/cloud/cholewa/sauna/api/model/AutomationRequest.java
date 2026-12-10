package cloud.cholewa.sauna.api.model;

//The body of PUT /home/sauna/preheat/automation (HAS-596): enabled - the switch of the automation of the preheat, required
public record AutomationRequest(Boolean enabled) {
}
