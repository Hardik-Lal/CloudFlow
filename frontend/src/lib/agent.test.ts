import { describe, expect, it } from "vitest";
import { actionStage } from "./agent";

describe("actionStage", () => {
  it("never presents an unapproved change as done", () => {
    expect(actionStage({ mutates: true, status: "AWAITING_APPROVAL" })).toBe("suggestion");
    expect(actionStage({ mutates: true, status: "PROPOSED" })).toBe("suggestion");
  });

  it("separates lookups from changes", () => {
    expect(actionStage({ mutates: false, status: "SUCCEEDED" })).toBe("lookup");
    expect(actionStage({ mutates: true, status: "SUCCEEDED" })).toBe("change");
    expect(actionStage({ mutates: true, status: "REJECTED" })).toBe("change");
  });
});
