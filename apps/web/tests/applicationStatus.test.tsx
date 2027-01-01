import { expect, test } from "bun:test";
import { renderToStaticMarkup } from "react-dom/server";
import ApplicationStatus from "../src/components/ApplicationStatus";

test("account and admin views distinguish cancelled applications from pending ones", () => {
  for (const compact of [false, true]) {
    for (const label of ["Accepted", "Pending", "Denied", "Cancelled"]) {
      const html = renderToStaticMarkup(<ApplicationStatus status={label.toLowerCase()} compact={compact} />);
      expect(html).toContain(`>${label}</span>`);
    }
  }
});
