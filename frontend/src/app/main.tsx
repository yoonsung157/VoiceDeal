import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { App } from './App';
import './styles.css';
import { installErrorLog } from '../shared/errorLog';

// 오류 신고에 함께 보낼 최근 화면 오류를 모으기 시작한다.
installErrorLog();

createRoot(document.getElementById('root')!).render(<StrictMode><App /></StrictMode>);
