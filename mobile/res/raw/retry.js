(() => {
    if (top !== window || location.origin !== 'https://faptap.net' || window.__shuffleCancelRetry) return;
    const request = window.fetch.bind(window);
    const host = 'https://www.handyfeeling.com';
    const setup = host + '/api/handy-rest/v3/hssp/setup';
    let active;
    window.__shuffleCancelRetry = () => active?.abort();
    window.addEventListener('pagehide', window.__shuffleCancelRetry);

    function valid(csv) {
        if (!csv || csv.length > 2000000) return false;
        const rows = csv.split(/\r?\n/);
        if (rows.at(-1) === '') rows.pop();
        let last = -1;
        for (const row of rows) {
            if (!/^\d{1,10},\d{1,3}$/.test(row)) return false;
            const [time, value] = row.split(',').map(Number);
            if (time < last || time > 2147483647 || value > 100) return false;
            last = time;
        }
        return rows.length >= 2 && last > 0;
    }

    window.fetch = async function(input, init) {
        if (input !== setup || init?.method !== 'PUT' || typeof init.body !== 'string')
            return request(input, init);
        active?.abort();
        const control = active = new AbortController();
        const signal = control.signal;
        const page = location.pathname;
        const current = () => !signal.aborted && !init.signal?.aborted && location.pathname === page
            && /^\/v\/\d{1,20}\/?$/.test(page) && !document.hidden;
        const first = await request(input, init);
        if (first.status !== 400 || !current()) return first;
        const timer = setTimeout(() => control.abort(), 14000);
        try {
            const body = JSON.parse(init.body);
            const url = new URL(body.url);
            if (url.origin !== location.origin || url.username || url.password || url.hash ||
                !/^\/api\/assets\/scripts\/\d{1,20}\.csv$/.test(url.pathname)) return first;
            console.log('[Shuffle] retry CSV');
            const options = {signal, redirect:'error', referrerPolicy:'no-referrer', cache:'no-store'};
            // Use the player's session URL. The device download token is for the remote fetch only.
            const source = await request(url.origin + url.pathname + (url.searchParams.has('reverse') ? '?reverse' : ''),
                {...options, credentials:'same-origin'});
            if (!source.ok || Number(source.headers.get('Content-Length')) > 2000000) return first;
            const csv = await source.text();
            if (!current() || !valid(csv)) return first;
            const form = new FormData();
            form.append('file', new Blob([csv], {type:'text/csv'}), 'sync.csv');
            const upload = await request(host + '/api/hosting/v2/upload', {
                ...options, method:'POST', credentials:'omit', body:form
            });
            if (!upload.ok) return first;
            const file = new URL((await upload.json()).url);
            if (!current() || file.origin !== host || file.username || file.password ||
                !/^\/api\/(?:hosting\/v\d+|script\/v\d+\/hosting)\/download\/[\w-]+$/.test(file.pathname))
                return first;
            console.log('[Shuffle] retry setup');
            return await request(setup, {...init, ...options, body:JSON.stringify({...body, url:file.href})});
        } catch {
            return first;
        } finally {
            clearTimeout(timer);
        }
    };
})();
