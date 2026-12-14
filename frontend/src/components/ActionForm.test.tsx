import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import type { OntologyObject } from "../lib/api";
import { ActionForm, blocked, type ActionDef } from "./ActionForm";

// Shaped like /api/ontology, which sends unset fields as null.
const action: ActionDef = {
  name: "markEvacuating",
  displayName: "Mark evacuating",
  parameters: { reason: { type: "string", required: true, maxLength: 280 } },
  preconditions: [{ property: "status", equals: null, notEquals: "evacuating" }],
  edits: { status: { value: "evacuating", param: null }, statusNote: { value: null, param: "reason" } },
};

const hospital: OntologyObject = {
  type: "Hospital",
  id: "100244",
  title: "Cape Coral Hospital",
  properties: { status: "open" },
  geometry: null,
};

function renderForm(fetchMock: typeof fetch) {
  vi.stubGlobal("fetch", fetchMock);
  const client = new QueryClient({ defaultOptions: { mutations: { retry: false } } });
  render(
    <QueryClientProvider client={client}>
      <ActionForm action={action} object={hospital} user="arnav" onUser={() => {}} />
    </QueryClientProvider>,
  );
}

function json(status: number, body: unknown) {
  return Promise.resolve(new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } }));
}

afterEach(() => vi.unstubAllGlobals());

describe("blocked", () => {
  it("allows an open hospital and blocks one already evacuating", () => {
    expect(blocked(action, hospital)).toBeNull();
    expect(blocked(action, { ...hospital, properties: { status: "evacuating" } })).toBe("Already evacuating");
  });
});

describe("ActionForm", () => {
  it("sends the action with the user header", async () => {
    const fetchMock = vi.fn(() => json(200, { object: hospital, audit: {} }));
    renderForm(fetchMock as unknown as typeof fetch);

    await userEvent.click(screen.getByRole("button", { name: "Mark evacuating" }));
    await userEvent.type(screen.getByLabelText("Reason"), "Surge forecast");
    await userEvent.click(screen.getByRole("button", { name: "Mark evacuating" }));

    expect(fetchMock).toHaveBeenCalledTimes(1);
    const [path, init] = fetchMock.mock.calls[0] as unknown as [string, RequestInit];
    expect(path).toBe("/api/actions/markEvacuating");
    expect((init.headers as Record<string, string>)["X-Landfall-User"]).toBe("arnav");
    expect(JSON.parse(init.body as string)).toEqual({ objectId: "100244", parameters: { reason: "Surge forecast" } });
  });

  it("shows the server's field errors", async () => {
    renderForm((() => json(400, { detail: "invalid parameters", fields: { reason: "required" } })) as unknown as typeof fetch);

    await userEvent.click(screen.getByRole("button", { name: "Mark evacuating" }));
    await userEvent.click(screen.getByRole("button", { name: "Mark evacuating" }));

    expect(await screen.findByText("required")).toBeInTheDocument();
  });
});
