export interface ConfirmRequest {
    title: string;
    message: string;
    action: string;
    /** Red button: something is deleted or thrown away. */
    danger?: boolean;
}

type Handler = (request: ConfirmRequest) => Promise<boolean>;
let handler: Handler = () => Promise.resolve(false);

/** Called once by ConfirmHost, which shows the question. */
export const setConfirmHandler = (next: Handler) => {
    handler = next;
};

/** Asks before something that can't be taken back; resolves to the answer. */
export const confirm = (request: ConfirmRequest) => handler(request);
