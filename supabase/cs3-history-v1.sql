-- Run only in your NEW personal CS3 Supabase project, not in the official Nuvio backend.
-- No service-role key is used in either app.
begin;
create table if not exists public.cs3_watch_history_v1 (
    owner_id uuid not null default auth.uid() references auth.users(id) on delete cascade,
    scope_key text not null check (scope_key ~ '^[0-9a-f]{64}$'),
    title_key text not null check (title_key ~ '^[0-9a-f]{64}$'),
    episode_key text not null check (episode_key ~ '^[0-9a-f]{64}$'),
    content_type text not null check (content_type in ('movie','series')),
    title text not null check (char_length(title) between 1 and 300),
    poster text check (char_length(poster) <= 500 and poster ~ '^https://[^?#]+$'),
    background text check (char_length(background) <= 500 and background ~ '^https://[^?#]+$'),
    provider text check (char_length(provider) <= 120),
    season integer check (season between 0 and 10000),
    episode integer check (episode between 0 and 100000),
    episode_title text check (char_length(episode_title) <= 200),
    position_ms bigint not null check (position_ms >= 0),
    duration_ms bigint not null check (duration_ms between 1 and 604800000 and position_ms <= duration_ms),
    last_watched bigint not null check (last_watched > 0),
    completed boolean not null default false,
    primary key (owner_id, scope_key, episode_key)
);
create index if not exists cs3_watch_history_v1_latest on public.cs3_watch_history_v1(owner_id, scope_key, last_watched desc);
alter table public.cs3_watch_history_v1 enable row level security;
revoke all on public.cs3_watch_history_v1 from anon, authenticated;
grant select, insert, update, delete on public.cs3_watch_history_v1 to authenticated;
drop policy if exists cs3_history_own_rows on public.cs3_watch_history_v1;
create policy cs3_history_own_rows on public.cs3_watch_history_v1
    for all to authenticated using (owner_id = (select auth.uid())) with check (owner_id = (select auth.uid()));

create or replace function public.cs3_history_push_v1(p_scope text, p_rows jsonb)
returns void language plpgsql security invoker set search_path = '' as $$
begin
    if auth.uid() is null or p_scope is null or p_scope !~ '^[0-9a-f]{64}$' then
        raise exception 'Invalid history scope';
    end if;
    if jsonb_typeof(p_rows) is distinct from 'array' then raise exception 'Invalid history batch'; end if;
    if jsonb_array_length(p_rows) > 30 or octet_length(p_rows::text) > 100000 then
        raise exception 'History batch too large';
    end if;
    insert into public.cs3_watch_history_v1 as h
        (owner_id,scope_key,title_key,episode_key,content_type,title,poster,background,provider,
         season,episode,episode_title,position_ms,duration_ms,last_watched,completed)
    select auth.uid(),p_scope,r.title_key,r.episode_key,r.content_type,r.title,r.poster,r.background,r.provider,
        r.season,r.episode,r.episode_title,r.position_ms,r.duration_ms,r.last_watched,r.completed
    from jsonb_to_recordset(p_rows) as r(title_key text,episode_key text,content_type text,title text,
        poster text,background text,provider text,season integer,episode integer,episode_title text,
        position_ms bigint,duration_ms bigint,last_watched bigint,completed boolean)
    where r.last_watched <= floor(extract(epoch from now()) * 1000)::bigint + 300000
    on conflict (owner_id,scope_key,episode_key) do update set
        title_key=excluded.title_key,content_type=excluded.content_type,title=excluded.title,
        poster=excluded.poster,background=excluded.background,provider=excluded.provider,
        season=excluded.season,episode=excluded.episode,episode_title=excluded.episode_title,
        position_ms=excluded.position_ms,duration_ms=excluded.duration_ms,
        last_watched=excluded.last_watched,completed=excluded.completed
    where excluded.last_watched > h.last_watched;
end $$;

create or replace function public.cs3_history_pull_v1(p_scope text)
returns table(title_key text,episode_key text,content_type text,title text,poster text,background text,
    provider text,season integer,episode integer,episode_title text,position_ms bigint,duration_ms bigint,
    last_watched bigint,completed boolean)
language sql stable security invoker set search_path = '' as $$
    select h.title_key,h.episode_key,h.content_type,h.title,h.poster,h.background,h.provider,
        h.season,h.episode,h.episode_title,h.position_ms,h.duration_ms,h.last_watched,h.completed
    from public.cs3_watch_history_v1 h
    where h.owner_id=(select auth.uid()) and h.scope_key=p_scope
    order by h.last_watched desc,h.episode_key limit 200
$$;
revoke all on function public.cs3_history_push_v1(text,jsonb) from public, anon;
revoke all on function public.cs3_history_pull_v1(text) from public, anon;
grant execute on function public.cs3_history_push_v1(text,jsonb) to authenticated;
grant execute on function public.cs3_history_pull_v1(text) to authenticated;
commit;
